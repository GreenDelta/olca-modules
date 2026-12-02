package org.openlca.ipc;

import static org.junit.Assert.*;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.openlca.core.DataDir;
import org.openlca.core.database.Derby;
import org.openlca.core.database.IDatabase;
import org.openlca.core.services.ServerConfig;

import com.google.gson.Gson;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/// Tests the HTTP behavior of the IPC server with its own server instance, as
/// the shutdown test stops the server.
public class ServerTest {

	private final HttpClient http = HttpClient.newHttpClient();
	private final Gson gson = new Gson();
	private IDatabase db;
	private Server server;
	private String url;
	private boolean shutdown;

	@Before
	public void setup() throws IOException {
		int port;
		try (var socket = new ServerSocket(0)) {
			port = socket.getLocalPort();
		}
		db = Derby.createInMemory();
		var config = ServerConfig.defaultOf(db)
			.withDataDir(DataDir.get())
			.withPort(port)
			.get();
		server = new Server(config)
			.withDefaultHandlers()
			.withServlet("/files/*", new HelloServlet());
		server.start().orElseThrow();
		url = "http://localhost:" + port;
	}

	@After
	public void tearDown() throws IOException {
		server.stop();
		if (!shutdown) {
			db.close();
		}
	}

	@Test
	public void testPostOnAnyPath() throws Exception {
		var r = post("/some/path", "{\"jsonrpc\":\"2.0\",\"id\":1,"
			+ "\"method\":\"data/get/descriptors\",\"params\":{\"@type\":\"Flow\"}}");
		assertEquals(200, r.statusCode());
		assertEquals("*", r.headers()
			.firstValue("Access-Control-Allow-Origin").orElse(null));
		var resp = gson.fromJson(r.body(), RpcResponse.class);
		assertNull(resp.error);
		assertTrue(resp.result.isJsonArray());
	}

	@Test
	public void testGetIsRejected() throws Exception {
		var r = http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
			HttpResponse.BodyHandlers.ofString());
		assertEquals(200, r.statusCode());
		assertEquals(-32600, errorCode(r.body()));
	}

	@Test
	public void testMountedServlet() throws Exception {
		var r = http.send(
			HttpRequest.newBuilder(URI.create(url + "/files/a.txt")).GET().build(),
			HttpResponse.BodyHandlers.ofString());
		assertEquals(200, r.statusCode());
		assertEquals("hello /a.txt", r.body());
	}

	@Test
	public void testInvalidAndEmptyBody() throws Exception {
		assertEquals(-32600, errorCode(post("/", "{ no json").body()));
		assertEquals(-32600, errorCode(post("/", "").body()));
	}

	@Test
	public void testUnknownMethod() throws Exception {
		var r = post("/", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"foo/bar\"}");
		assertEquals(-32601, errorCode(r.body()));
	}

	@Test
	public void testVersion() throws Exception {
		var r = post("/", "{\"jsonrpc\":\"2.0\",\"id\":1,"
			+ "\"method\":\"runtime/version\"}");
		var resp = gson.fromJson(r.body(), RpcResponse.class);
		assertNull(resp.error);
		var obj = resp.result.getAsJsonObject();
		assertEquals("openLCA IPC", obj.get("name").getAsString());
		assertEquals(Server.API_VERSION, obj.get("version").getAsString());
	}

	@Test
	public void testShutdown() throws Exception {
		var r = post("/", "{\"jsonrpc\":\"2.0\",\"id\":1,"
			+ "\"method\":\"runtime/shutdown\"}");
		var resp = gson.fromJson(r.body(), RpcResponse.class);
		assertNull(resp.error);
		assertEquals("ok", resp.result.getAsString());
		shutdown = true; // the database was closed by the server

		// the server is stopped in the background; it must not accept
		// connections anymore after a short time
		for (int i = 0; i < 50; i++) {
			try (var client = HttpClient.newHttpClient()) {
				var req = HttpRequest.newBuilder(URI.create(url))
					.POST(HttpRequest.BodyPublishers.ofString("{}"))
					.build();
				client.send(req, HttpResponse.BodyHandlers.ofString());
			} catch (IOException _) {
				return; // expected
			}
			Thread.sleep(100);
		}
		fail("the server still accepts requests after a shutdown");
	}

	private HttpResponse<String> post(String path, String body)
		throws Exception {
		var req = HttpRequest.newBuilder(URI.create(url + path))
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(body))
			.build();
		return http.send(req, HttpResponse.BodyHandlers.ofString());
	}

	private static class HelloServlet extends HttpServlet {
		@Override
		protected void doGet(HttpServletRequest req, HttpServletResponse resp)
			throws IOException {
			resp.getWriter().write("hello " + req.getPathInfo());
		}
	}

	private int errorCode(String body) {
		var resp = gson.fromJson(body, RpcResponse.class);
		assertNotNull(resp.error);
		return resp.error.code;
	}
}
