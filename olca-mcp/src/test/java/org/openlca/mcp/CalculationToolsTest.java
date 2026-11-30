package org.openlca.mcp;

import static org.junit.Assert.*;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.openlca.core.database.Derby;
import org.openlca.core.database.IDatabase;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import tools.jackson.databind.json.JsonMapper;

/// Tests the calculation tools via the MCP client of the SDK.
public class CalculationToolsTest {

	private static IDatabase db;
	private static TestModel model;

	private McpServer server;
	private McpSyncClient client;

	@BeforeClass
	public static void setupDb() {
		db = Derby.createInMemory();
		model = TestModel.create(db);
	}

	@AfterClass
	public static void closeDb() throws Exception {
		db.close();
	}

	@Before
	public void setup() throws Exception {
		int port;
		try (var socket = new ServerSocket(0)) {
			port = socket.getLocalPort();
		}
		server = McpServer.of(db).withPort(port).start();
		var json = new JacksonMcpJsonMapper(JsonMapper.builder().build());
		var transport = HttpClientStreamableHttpTransport
			.builder("http://127.0.0.1:" + port)
			.endpoint(McpEndpoint.PATH)
			.jsonMapper(json)
			.build();
		client = McpClient.sync(transport).build();
		client.initialize();
	}

	@After
	public void tearDown() {
		client.close();
		server.stop();
	}

	@Test
	public void testCalculateOverviewDispose() {
		// calculate
		var calc = call("calculate", Map.of(
			"targetId", model.system().refId,
			"impactMethodId", model.method().refId));
		var resultId = calc.get("resultId").getAsString();
		assertEquals("ready", calc.get("state").getAsString());
		var impact = calc.getAsJsonArray("totalImpacts")
			.get(0).getAsJsonObject();
		assertEquals("GWP", impact.get("name").getAsString());
		assertEquals("kg CO2 eq", impact.get("refUnit").getAsString());
		assertEquals(2.125, impact.get("amount").getAsDouble(), 1e-10);

		// overview with inventory flows
		var overview = call("get_result_overview", Map.of(
			"resultId", resultId,
			"include", List.of("impacts", "flows"),
			"flowDirection", "output"));
		var flows = overview.getAsJsonObject("totalFlows");
		assertEquals(1, flows.get("total").getAsInt());
		var co2 = flows.getAsJsonArray("items").get(0).getAsJsonObject();
		assertEquals("CO2", co2.get("name").getAsString());
		assertEquals(2.125, co2.get("amount").getAsDouble(), 1e-10);

		// list and dispose
		var list = call("list_results", Map.of());
		assertEquals(1, list.getAsJsonArray("results").size());
		call("dispose_result", Map.of("resultId", resultId));
		assertTrue(call("list_results", Map.of())
			.getAsJsonArray("results").isEmpty());

		// a disposed result cannot be used anymore
		var err = client.callTool(CallToolRequest.builder("get_result_overview")
			.arguments(Map.of("resultId", resultId))
			.build());
		assertTrue(err.isError());
	}

	@Test
	public void testInvalidTarget() {
		var r = client.callTool(CallToolRequest.builder("calculate")
			.arguments(Map.of("targetId", "does-not-exist"))
			.build());
		assertTrue(r.isError());
		assertTrue(server.endpoint().results().list().isEmpty());
	}

	@Test
	public void testStopDisposesResults() {
		call("calculate", Map.of(
			"targetId", model.system().refId,
			"impactMethodId", model.method().refId));
		var results = server.endpoint().results();
		assertEquals(1, results.list().size());
		server.stop();
		assertTrue(results.list().isEmpty());
	}

	private JsonObject call(String tool, Map<String, Object> args) {
		var r = client.callTool(CallToolRequest.builder(tool)
			.arguments(args)
			.build());
		var text = ((McpSchema.TextContent) r.content().getFirst()).text();
		assertFalse(tool + " failed: " + text, r.isError());
		return JsonParser.parseString(text).getAsJsonObject();
	}

	static int freePort() throws IOException {
		try (var socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}
}
