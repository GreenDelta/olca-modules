package org.openlca.mcp;

import static org.junit.Assert.*;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.openlca.commons.Res;
import org.openlca.core.database.Derby;
import org.openlca.core.database.IDatabase;
import org.openlca.core.model.Flow;
import org.openlca.core.model.FlowType;
import org.openlca.mcp.tools.McpTool;
import org.openlca.mcp.tools.ToolCall;
import org.openlca.mcp.tools.ToolResults;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import tools.jackson.databind.json.JsonMapper;

/// Tests the server with the MCP client of the SDK over HTTP.
public class McpServerTest {

	private static IDatabase db;

	@BeforeClass
	public static void setup() {
		db = Derby.createInMemory();
		db.insert(Flow.of("Steel", FlowType.PRODUCT_FLOW, null));
	}

	@AfterClass
	public static void tearDown() throws Exception {
		db.close();
	}

	@Test
	public void testCoreAndExtensionTools() throws Exception {
		var events = new CopyOnWriteArrayList<ToolCallEvent>();
		var server = McpServer.of(db)
			.withPort(freePort())
			.withExtension(reg -> reg
				.instructions("Use echo to test the connection.")
				.tool(new McpRegistryTest.EchoTool(), """
					{
					  "name": "echo",
					  "description": "Returns the message.",
					  "inputSchema": {
					    "type": "object",
					    "properties": { "message": { "type": "string" } }
					  },
					  "annotations": { "readOnlyHint": true }
					}"""))
			.start()
			.orElseThrow();
		server.addListener(events::add);

		try (var client = clientOf(server)) {
			var init = client.initialize();
			assertEquals("openLCA", init.serverInfo().name());
			assertEquals("openLCA MCP", init.serverInfo().title());
			assertEquals(McpEndpoint.API_VERSION, init.serverInfo().version());
			assertTrue(init.instructions().contains("search_data"));
			assertTrue(init.instructions().contains("Use echo"));

			var tools = toolNamesOf(client);
			assertEquals(15, tools.size()); // 14 core tools + echo
			assertTrue(tools.contains("echo"));
			assertTrue(tools.contains("save_data"));

			var echo = client.callTool(CallToolRequest.builder("echo")
				.arguments(Map.of("message", "hello"))
				.build());
			assertEquals("hello", textOf(echo));

			var search = client.callTool(CallToolRequest.builder("search_data")
				.arguments(Map.of("type", "Flow", "query", "steel"))
				.build());
			assertFalse(search.isError());
			assertTrue(textOf(search).contains("\"total\":1"));
		} finally {
			server.stop();
		}

		assertEquals(List.of("echo", "search_data"),
			events.stream().map(ToolCallEvent::tool).toList());
	}

	@Test
	public void testProgressAndLogging() throws Exception {
		McpTool slowTool = new McpTool() {
			@Override
			public String name() {
				return "slow";
			}

			@Override
			public CallToolResult call(ToolCall call) {
				call.log("starting");
				call.progress(1, 2.0, "half way");
				call.progress(2, 2.0, "done");
				return ToolResults.text("finished");
			}
		};
		var server = McpServer.of(db)
			.withPort(freePort())
			.withExtension(reg -> reg.tool(slowTool, """
				{"name": "slow", "inputSchema": {"type": "object"}}"""))
			.start()
			.orElseThrow();

		var progress = new CopyOnWriteArrayList<McpSchema.ProgressNotification>();
		var logs = new CopyOnWriteArrayList<McpSchema.LoggingMessageNotification>();
		var json = new JacksonMcpJsonMapper(JsonMapper.builder().build());
		var transport = HttpClientStreamableHttpTransport
			.builder("http://127.0.0.1:" + server.port())
			.endpoint(McpEndpoint.PATH)
			.jsonMapper(json)
			.build();
		try (var client = McpClient.sync(transport)
			.progressConsumer(progress::add)
			.loggingConsumer(logs::add)
			.build()) {
			client.initialize();
			var result = client.callTool(CallToolRequest.builder("slow")
				.arguments(Map.of())
				.progressToken("token-1")
				.build());
			assertEquals("finished", textOf(result));

			// notifications are delivered asynchronously
			for (int i = 0; i < 50 && (progress.size() < 2 || logs.isEmpty()); i++) {
				Thread.sleep(50);
			}
			assertEquals(2, progress.size());
			assertEquals("token-1", progress.getFirst().progressToken());
			assertEquals("done", progress.get(1).message());
			assertEquals(1, logs.size());
			assertEquals("starting", logs.getFirst().data());
			assertEquals("slow", logs.getFirst().logger());
		} finally {
			server.stop();
		}
	}

	@Test
	public void testReadOnly() throws Exception {
		var server = McpServer.of(db)
			.withPort(freePort())
			.withReadOnly(true)
			.start()
			.orElseThrow();
		try (var client = clientOf(server)) {
			client.initialize();
			assertEquals(Set.of(
					"search_data", "get_data", "get_providers",
					"get_usages", "get_parameters",
					// calculations do not change the database
					"calculate", "get_result_overview", "list_results",
					"dispose_result", "get_contributions", "get_upstream_tree"),
				toolNamesOf(client));
		} finally {
			server.stop();
		}
	}

	@Test
	public void testForeignOriginIsRejected() throws Exception {
		var server = McpServer.of(db)
			.withPort(freePort())
			.start()
			.orElseThrow();
		try {
			var req = HttpRequest.newBuilder(URI.create(server.url()))
				.header("Content-Type", "application/json")
				.header("Accept", "application/json, text/event-stream")
				.header("Origin", "https://example.com")
				.POST(HttpRequest.BodyPublishers.ofString(
					"{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
				.build();
			try (var http = HttpClient.newHttpClient()) {
				var resp = http.send(req, HttpResponse.BodyHandlers.ofString());
				assertTrue("status: " + resp.statusCode(), resp.statusCode() >= 400);
			}
		} finally {
			server.stop();
		}
	}

	@Test
	public void testPortInUse() throws Exception {
		var port = freePort();
		var server = McpServer.of(db).withPort(port).start().orElseThrow();
		try {
			var res = McpServer.of(db).withPort(port).start();
			assertTrue("a second server on the same port should fail to start",
				res instanceof Res.Err<?> err
					&& err.cause().orElse(null) instanceof IOException);
		} finally {
			server.stop();
		}
	}

	private static McpSyncClient clientOf(McpServer server) {
		var json = new JacksonMcpJsonMapper(JsonMapper.builder().build());
		var transport = HttpClientStreamableHttpTransport
			.builder("http://127.0.0.1:" + server.port())
			.endpoint(McpEndpoint.PATH)
			.jsonMapper(json)
			.build();
		return McpClient.sync(transport).build();
	}

	private static Set<String> toolNamesOf(McpSyncClient client) {
		return client.listTools().tools().stream()
			.map(McpSchema.Tool::name)
			.collect(Collectors.toSet());
	}

	private static String textOf(McpSchema.CallToolResult result) {
		return ((McpSchema.TextContent) result.content().getFirst()).text();
	}

	private static int freePort() throws IOException {
		try (var socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}
}
