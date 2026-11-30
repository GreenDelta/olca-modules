package org.openlca.mcp.tools;

import java.time.Duration;
import java.util.Set;

import org.openlca.core.services.Response;
import org.openlca.core.services.ResultState;

import com.google.gson.JsonObject;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/// Returns the total results of a calculation: impacts (also normalized and
/// weighted), costs, and the inventory flows with the largest amounts. If the
/// calculation is still running, the tool waits for it.
class ResultOverviewTool implements McpTool {

	private static final int DEFAULT_FLOW_LIMIT = 20;
	private static final int MAX_FLOW_LIMIT = 500;

	private final ToolContext ctx;

	ResultOverviewTool(ToolContext ctx) {
		this.ctx = ctx;
	}

	@Override
	public String name() {
		return "get_result_overview";
	}

	@Override
	public CallToolResult call(ToolCall call) {
		var args = call.args();
		var id = args.string("resultId").orElse(null);
		if (id == null)
			return ToolResults.error("a resultId is required");
		var store = ctx.results();
		var info = store.touch(id).orElse(null);
		if (info == null)
			return ToolResults.error("no result with ID " + id
				+ "; it was disposed or never existed; use list_results");

		int wait = Math.clamp(
			args.integer("maxWaitSeconds", CalculateTool.DEFAULT_WAIT_SECONDS),
			0, CalculateTool.MAX_WAIT_SECONDS);
		var state = store.await(id, Duration.ofSeconds(wait), call);
		var encoder = new ResultJson(ctx.db());
		var obj = encoder.info(info, state);
		if (!(state instanceof ResultState.Ready ready)) {
			if (state instanceof ResultState.Scheduled)
				return ToolResults.json(obj);
			// a failed calculation has no result to keep
			store.dispose(id);
			return ToolResults.error(obj.toString());
		}

		var include = includesOf(args);
		var direction = args.string("flowDirection").orElse(null);
		var query = args.string("flowQuery").orElse(null);
		int limit = Math.clamp(
			args.integer("flowLimit", DEFAULT_FLOW_LIMIT), 1, MAX_FLOW_LIMIT);
		var setup = info.setup();

		var r = ready.withResult(result -> {
			if (include.contains("impacts") && result.hasImpacts()) {
				obj.add("totalImpacts", encoder.impacts(result.getTotalImpacts()));
			}
			if (setup.nwSet() != null && result.hasImpacts()) {
				if (include.contains("normalized")) {
					obj.add("normalizedImpacts",
						encoder.nwImpacts(result, setup, false));
				}
				if (include.contains("weighted")) {
					obj.add("weightedImpacts",
						encoder.nwImpacts(result, setup, true));
				}
			}
			if (include.contains("costs") && result.hasCosts()) {
				obj.add("totalCosts", encoder.costs(result));
			}
			if (include.contains("flows") && result.hasEnviFlows()) {
				obj.add("totalFlows",
					encoder.flows(result, direction, query, limit));
			}
			return Response.<JsonObject>empty();
		});
		if (r.isError())
			return ToolResults.error(r.error());
		return ToolResults.json(obj);
	}

	private static Set<String> includesOf(ToolArgs args) {
		var array = args.jsonArray("include").orElse(null);
		if (array == null || array.isEmpty())
			return Set.of("impacts", "normalized", "weighted", "costs");
		var set = new java.util.HashSet<String>();
		for (var e : array) {
			if (e.isJsonPrimitive()) {
				set.add(e.getAsString());
			}
		}
		return set;
	}
}
