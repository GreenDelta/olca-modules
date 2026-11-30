package org.openlca.mcp.tools;

import org.openlca.core.services.ResultState;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/// Lists the open calculation results without counting this as an access, so
/// that listing does not prevent the automatic disposal of idle results.
class ListResultsTool implements McpTool {

	private final ToolContext ctx;

	ListResultsTool(ToolContext ctx) {
		this.ctx = ctx;
	}

	@Override
	public String name() {
		return "list_results";
	}

	@Override
	public CallToolResult call(ToolCall call) {
		var store = ctx.results();
		var encoder = new ResultJson(ctx.db());
		var items = new JsonArray();
		for (var info : store.list()) {
			// we do not call `store.state` here, as it marks the result as
			// accessed; thus, we do not report the state of the results
			var obj = encoder.info(info, ResultState.empty(info.id()));
			obj.remove("state");
			items.add(obj);
		}
		var obj = new JsonObject();
		obj.addProperty("maxResults", store.maxResults());
		obj.addProperty("idleTimeoutMinutes", store.idleTimeout().toMinutes());
		obj.add("results", items);
		return ToolResults.json(obj);
	}
}
