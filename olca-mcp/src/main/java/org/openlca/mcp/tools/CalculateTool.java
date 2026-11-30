package org.openlca.mcp.tools;

import java.time.Duration;

import org.openlca.core.io.DbEntityResolver;
import org.openlca.core.services.JsonCalculationSetup;
import org.openlca.core.services.Response;
import org.openlca.core.services.ResultState;

import com.google.gson.JsonObject;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/// Calculates a product system or process. The tool waits until the result is
/// ready (reporting the progress) or the maximum waiting time is over. If the
/// result is ready, the total impacts are returned directly.
class CalculateTool implements McpTool {

	static final int DEFAULT_WAIT_SECONDS = 60;
	static final int MAX_WAIT_SECONDS = 600;

	private final ToolContext ctx;

	CalculateTool(ToolContext ctx) {
		this.ctx = ctx;
	}

	@Override
	public String name() {
		return "calculate";
	}

	@Override
	public CallToolResult call(ToolCall call) {
		var args = call.args();
		var targetId = args.string("targetId").orElse(null);
		if (targetId == null)
			return ToolResults.error(
				"the @id of a product system or process is required in targetId");

		// build the setup in the JSON format of the IPC protocol
		var json = new JsonObject();
		var target = new JsonObject();
		target.addProperty("@type",
			args.string("targetType").orElse("ProductSystem"));
		target.addProperty("@id", targetId);
		json.add("target", target);
		args.string("impactMethodId").ifPresent(id -> json.add(
			"impactMethod", refOf(id)));
		args.string("nwSetId").ifPresent(id -> json.add("nwSet", refOf(id)));
		args.number("amount").ifPresent(a -> json.addProperty("amount", a));
		json.addProperty("allocation",
			args.string("allocation").orElse("USE_DEFAULT_ALLOCATION"));
		json.addProperty("withCosts", args.bool("withCosts", false));
		json.addProperty("withRegionalization",
			args.bool("withRegionalization", false));
		args.jsonArray("parameters").ifPresent(
			params -> json.add("parameters", params));

		var setup = JsonCalculationSetup.readFrom(
			json, DbEntityResolver.of(ctx.db()));
		if (setup.hasError())
			return ToolResults.error("invalid calculation setup: " + setup.error());

		var store = ctx.results();
		var info = store.calculate(setup.setup());
		call.progress(0, null, "calculation started");
		int wait = Math.clamp(
			args.integer("maxWaitSeconds", DEFAULT_WAIT_SECONDS),
			0, MAX_WAIT_SECONDS);
		var state = store.await(info.id(), Duration.ofSeconds(wait), call);

		var encoder = new ResultJson(ctx.db());
		var obj = encoder.info(info, state);
		if (state instanceof ResultState.Ready ready) {
			ready.withResult(result -> {
				if (result.hasImpacts()) {
					obj.add("totalImpacts", encoder.impacts(result.getTotalImpacts()));
				}
				if (result.hasCosts()) {
					obj.add("totalCosts", encoder.costs(result));
				}
				return Response.empty();
			});
			obj.addProperty("note", "Use get_result_overview for more results; "
				+ "call dispose_result when you no longer need this result.");
		} else if (state instanceof ResultState.Scheduled) {
			obj.addProperty("note", "The calculation is still running; call "
				+ "get_result_overview with this resultId to wait for it.");
		} else if (state instanceof ResultState.Failed) {
			store.dispose(info.id());
			return ToolResults.error(obj.toString());
		}
		return ToolResults.json(obj);
	}

	private static JsonObject refOf(String id) {
		var ref = new JsonObject();
		ref.addProperty("@id", id);
		return ref;
	}
}
