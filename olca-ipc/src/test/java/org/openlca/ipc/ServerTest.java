package org.openlca.ipc;

import static org.junit.Assert.*;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.openlca.core.DataDir;
import org.openlca.core.database.Derby;
import org.openlca.core.database.IDatabase;
import org.openlca.core.model.Flow;
import org.openlca.core.model.FlowProperty;
import org.openlca.core.model.Process;
import org.openlca.core.model.UnitGroup;
import org.openlca.core.services.ServerConfig;

import com.google.gson.Gson;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/// Tests the HTTP behavior of the IPC server with its own server instance, as
/// the tests stop the server. They use the shared database of the tests,
/// except the shutdown test, as a shutdown closes the database.
public class ServerTest {

	private final HttpClient http = HttpClient.newHttpClient();
	private final Gson gson = new Gson();
	private static final String VERSION_CALL =
		"{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"runtime/version\"}";

	private IDatabase db = Tests.getDb();
	private Server server;
	private int port;
	private String url;

	@Before
	public void setup() throws IOException {
		server = startServer(false);
	}

	private Server startServer(boolean browserAccess) throws IOException {
		try (var socket = new ServerSocket(0)) {
			port = socket.getLocalPort();
		}
		var config = ServerConfig.defaultOf(db)
			.withDataDir(DataDir.get())
			.withPort(port)
			.withBrowserAccess(browserAccess)
			.get();
		var s = new Server(config)
			.withDefaultHandlers()
			.withServlet("/files/*", new HelloServlet());
		s.start().orElseThrow();
		url = "http://localhost:" + port;
		return s;
	}

	@After
	public void tearDown() {
		server.stop();
	}

	@Test
	public void testPostOnAnyPath() throws Exception {
		var r = post("/some/path", "{\"jsonrpc\":\"2.0\",\"id\":1,"
			+ "\"method\":\"data/get/descriptors\",\"params\":{\"@type\":\"Flow\"}}");
		assertEquals(200, r.statusCode());
		var resp = gson.fromJson(r.body(), RpcResponse.class);
		assertNull(resp.error);
		assertTrue(resp.result.isJsonArray());
	}

	@Test
	public void testNoCorsHeadersByDefault() throws Exception {
		var r = post("/", VERSION_CALL);
		assertEquals(200, r.statusCode());
		assertTrue(r.headers().firstValue("Access-Control-Allow-Origin").isEmpty());
	}

	@Test
	public void testOwnOrigin() throws Exception {
		for (var host : new String[]{"localhost", "127.0.0.1"}) {
			var r = post("/", VERSION_CALL, "http://" + host + ":" + port);
			assertEquals(200, r.statusCode());
			assertNull(gson.fromJson(r.body(), RpcResponse.class).error);
		}
	}

	@Test
	public void testForeignOriginIsRejected() throws Exception {
		var origins = new String[]{
			"https://example.com",
			"http://localhost:" + (port + 1), // other port
			"https://localhost:" + port, // other scheme
			"null", // e.g. a local file
		};
		for (var origin : origins) {
			var r = post("/", VERSION_CALL, origin);
			assertEquals(origin, 403, r.statusCode());
			assertTrue(r.headers().firstValue("Access-Control-Allow-Origin").isEmpty());
		}
		assertEquals(403, preflight("https://example.com").statusCode());
	}

	@Test
	public void testBrowserAccess() throws Exception {
		server.stop();
		server = startServer(true);
		var r = post("/", VERSION_CALL, "https://example.com");
		assertEquals(200, r.statusCode());
		assertEquals("*", r.headers()
			.firstValue("Access-Control-Allow-Origin").orElse(null));
		assertNull(gson.fromJson(r.body(), RpcResponse.class).error);

		var pre = preflight("https://example.com");
		assertEquals(204, pre.statusCode());
		assertEquals("*", pre.headers()
			.firstValue("Access-Control-Allow-Origin").orElse(null));
		assertTrue(pre.headers()
			.firstValue("Access-Control-Allow-Methods").orElse("").contains("POST"));
	}

	/// A web page of a foreign domain that is resolved to `127.0.0.1` (DNS
	/// rebinding) sends its own host name in the `Host` header.
	@Test
	public void testForeignHostIsRejected() throws Exception {
		assertEquals(200, statusOfRawPost("localhost:" + port));
		assertEquals(403, statusOfRawPost("attacker.example:" + port));

		// also when browser access is allowed
		server.stop();
		server = startServer(true);
		assertEquals(403, statusOfRawPost("attacker.example:" + port));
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
	public void testFreePort() throws Exception {
		var config = ServerConfig.defaultOf(db)
			.withDataDir(DataDir.get())
			.withPort(0)
			.withHost("127.0.0.1")
			.get();
		var s = new Server(config).withDefaultHandlers();
		s.start().orElseThrow();
		try {
			int port = s.getListeningPort();
			assertTrue(port > 0);
			// the own origin is checked against the actual port
			var origin = "http://127.0.0.1:" + port;
			var req = HttpRequest.newBuilder(URI.create(origin + "/"))
				.header("Origin", origin)
				.POST(HttpRequest.BodyPublishers.ofString(VERSION_CALL))
				.build();
			var r = http.send(req, HttpResponse.BodyHandlers.ofString());
			assertEquals(200, r.statusCode());
		} finally {
			s.stop();
		}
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
	public void testStopDisposesResults() throws Exception {
		var units = UnitGroup.of("Mass units", "kg");
		var mass = FlowProperty.of("Mass", units);
		var co2 = Flow.elementary("CO2", mass);
		var steel = Flow.product("Steel", mass);
		var process = Process.of("Steel production", steel);
		process.output(co2, 2);
		db.insert(units, mass, co2, steel, process);

		var r = post("/", "{\"jsonrpc\":\"2.0\",\"id\":1,"
			+ "\"method\":\"result/calculate\",\"params\":{\"target\":"
			+ "{\"@type\":\"Process\",\"@id\":\"" + process.refId + "\"}}}");
		var id = gson.fromJson(r.body(), RpcResponse.class)
			.result.getAsJsonObject().get("@id").getAsString();
		for (int i = 0; i < 100; i++) {
			var state = server.results().getState(id).value();
			if (state.has("isReady") && state.get("isReady").getAsBoolean())
				break;
			Thread.sleep(50);
		}
		assertTrue(server.results().getState(id).value()
			.get("isReady").getAsBoolean());

		server.stop();
		var state = server.results().getState(id).value();
		assertEquals("does not exist", state.get("error").getAsString());
		db.delete(process, steel, co2, mass, units);
	}

	@Test
	public void testShutdown() throws Exception {
		// a shutdown closes the database, so we use a separate one
		server.stop();
		db = Derby.createInMemory();
		server = startServer(false);

		var r = post("/", "{\"jsonrpc\":\"2.0\",\"id\":1,"
			+ "\"method\":\"runtime/shutdown\"}");
		var resp = gson.fromJson(r.body(), RpcResponse.class);
		assertNull(resp.error);
		assertEquals("ok", resp.result.getAsString());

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
		return post(path, body, null);
	}

	private HttpResponse<String> post(String path, String body, String origin)
		throws Exception {
		var req = HttpRequest.newBuilder(URI.create(url + path))
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(body));
		if (origin != null) {
			req.header("Origin", origin);
		}
		return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
	}

	private HttpResponse<String> preflight(String origin) throws Exception {
		var req = HttpRequest.newBuilder(URI.create(url))
			.header("Origin", origin)
			.header("Access-Control-Request-Method", "POST")
			.header("Access-Control-Request-Headers", "content-type")
			.method("OPTIONS", HttpRequest.BodyPublishers.noBody())
			.build();
		return http.send(req, HttpResponse.BodyHandlers.ofString());
	}

	/// Sends a request over a plain socket, as the HTTP client of Java does
	/// not allow to set the `Host` header. Returns the HTTP status code.
	private int statusOfRawPost(String host) throws IOException {
		try (var socket = new Socket("127.0.0.1", port)) {
			var request = "POST / HTTP/1.1\r\n"
				+ "Host: " + host + "\r\n"
				+ "Content-Type: application/json\r\n"
				+ "Content-Length: " + VERSION_CALL.length() + "\r\n"
				+ "Connection: close\r\n\r\n"
				+ VERSION_CALL;
			socket.getOutputStream().write(
				request.getBytes(StandardCharsets.UTF_8));
			var response = new String(
				socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			// e.g. `HTTP/1.1 200 OK`
			return Integer.parseInt(response.split(" ", 3)[1]);
		}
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
