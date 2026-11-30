package org.openlca.mcp.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/// Disposes a calculation result, or all results, to free the memory.
class DisposeResultTool implements McpTool {

	private final ToolContext ctx;

	DisposeResultTool(ToolContext ctx) {
		this.ctx = ctx;
	}

	@Override
	public String name() {
		return "dispose_result";
	}

	@Override
	public CallToolResult call(ToolCall call) {
		var args = call.args();
		var store = ctx.results();
		var disposed = new JsonArray();
		if (args.bool("all", false)) {
			for (var info : store.list()) {
				if (store.dispose(info.id())) {
					disposed.add(info.id());
				}
			}
		} else {
			var id = args.string("resultId").orElse(null);
			if (id == null)
				return ToolResults.error("a resultId or all=true is required");
			if (!store.dispose(id))
				return ToolResults.error("no result with ID " + id
					+ "; it was already disposed or never existed");
			disposed.add(id);
		}
		var obj = new JsonObject();
		obj.add("disposed", disposed);
		return ToolResults.json(obj);
	}
}
