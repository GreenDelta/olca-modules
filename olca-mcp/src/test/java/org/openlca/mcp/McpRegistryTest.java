package org.openlca.mcp;

import static org.junit.Assert.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.openlca.core.database.Derby;
import org.openlca.core.database.IDatabase;
import org.openlca.mcp.McpRegistry.ToolSpec;
import org.openlca.mcp.tools.CoreTools;
import org.openlca.mcp.tools.McpTool;
import org.openlca.mcp.tools.ToolCall;
import org.openlca.mcp.tools.ToolContext;
import org.openlca.mcp.tools.ToolResults;

import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import tools.jackson.databind.json.JsonMapper;

public class McpRegistryTest {

	private static IDatabase db;

	@BeforeClass
	public static void setup() {
		db = Derby.createInMemory();
	}

	@AfterClass
	public static void tearDown() throws Exception {
		db.close();
	}

	private McpRegistry registry() {
		var json = new JacksonMcpJsonMapper(JsonMapper.builder().build());
		return new McpRegistry(ToolContext.of(db, null), json);
	}

	@Test
	public void testCoreTools() {
		var reg = registry();
		new CoreTools().contribute(reg);
		var names = reg.tools().stream()
			.map(spec -> spec.tool().name())
			.collect(Collectors.toSet());
		assertEquals(Set.of(
			"search_data", "get_data", "save_data", "delete_data",
			"get_providers", "get_usages", "get_parameters",
			"create_product_system", "calculate", "get_result_overview",
			"list_results", "dispose_result", "get_contributions",
			"get_upstream_tree"), names);
		for (var spec : reg.tools()) {
			assertNotNull(spec.definition().description());
			assertNotNull(spec.definition().annotations());
		}
		assertTrue(reg.instructions().contains("search_data"));
	}

	@Test
	public void testDirectCallWithoutSession() {
		var reg = registry();
		new CoreTools().contribute(reg);
		var search = reg.tools().stream()
			.filter(spec -> spec.tool().name().equals("search_data"))
			.findFirst()
			.orElseThrow()
			.tool();
		var call = ToolCall.of("search_data", Map.of("type", "Flow"));
		assertFalse(call.hasProgress());
		call.progress(1, 2.0, "no session"); // must be a no-op
		call.log("no session");
		var result = search.call(call);
		assertFalse(result.isError());
	}

	@Test
	public void testJsonDefinition() {
		var reg = registry();
		reg.tool(new EchoTool(), """
			{
			  "name": "echo",
			  "description": "Returns the message.",
			  "inputSchema": {
			    "type": "object",
			    "properties": { "message": { "type": "string" } }
			  }
			}""");
		List<ToolSpec> tools = reg.tools();
		assertEquals(1, tools.size());
		assertEquals("echo", tools.getFirst().definition().name());
		assertTrue(tools.getFirst().changesData());
	}

	@Test
	public void testToolWithoutDataChanges() {
		var reg = registry();
		reg.toolWithoutDataChanges(new EchoTool(),
			"{\"name\": \"echo\", \"inputSchema\": {\"type\": \"object\"}}");
		assertFalse(reg.tools().getFirst().changesData());
	}

	@Test
	public void testToolWithoutDataChangesFromResource() {
		var reg = registry();
		reg.toolWithoutDataChanges(new FileTool());
		var spec = reg.tools().getFirst();
		assertEquals("write_test_file", spec.definition().name());
		assertFalse(spec.changesData());
	}

	@Test(expected = IllegalStateException.class)
	public void testDuplicateName() {
		var reg = registry();
		new CoreTools().contribute(reg);
		reg.tool(new McpTool() {
			@Override
			public String name() {
				return "search_data";
			}

			@Override
			public CallToolResult call(ToolCall call) {
				return ToolResults.text("");
			}
		}, "{\"name\": \"search_data\", \"inputSchema\": {\"type\": \"object\"}}");
	}

	@Test(expected = IllegalStateException.class)
	public void testDifferentName() {
		registry().tool(new EchoTool(),
			"{\"name\": \"other\", \"inputSchema\": {\"type\": \"object\"}}");
	}

	@Test(expected = IllegalStateException.class)
	public void testUnknownDataSetType() {
		registry().tool(new EchoTool(), """
			{
			  "name": "echo",
			  "inputSchema": {
			    "type": "object",
			    "properties": {
			      "type": { "type": "string", "enum": ["Process", "Unicorn"] }
			    }
			  }
			}""");
	}

	@Test(expected = IllegalStateException.class)
	public void testMissingDefinitionFile() {
		registry().tool(new EchoTool());
	}

	/// A tool with its definition in `schemas/write_test_file.json` of the
	/// test resources.
	static class FileTool implements McpTool {

		@Override
		public String name() {
			return "write_test_file";
		}

		@Override
		public CallToolResult call(ToolCall call) {
			return ToolResults.text("");
		}
	}

	static class EchoTool implements McpTool {

		@Override
		public String name() {
			return "echo";
		}

		@Override
		public CallToolResult call(ToolCall call) {
			return ToolResults.text(call.args().string("message").orElse(""));
		}
	}
}
