package org.openlca.mcp.tools;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

import org.openlca.core.matrix.index.TechFlow;
import org.openlca.core.model.Location;
import org.openlca.core.results.LcaResult;
import org.openlca.core.results.TechFlowValue;
import org.openlca.core.services.Response;
import org.openlca.jsonld.output.JsonRefs;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/// Returns the largest contributions to an impact category, an inventory flow,
/// or the costs of a result, grouped by process, elementary flow, or location.
/// The contributions are the direct contributions, i.e. they sum up to the
/// total result.
class ContributionsTool implements McpTool {

	private static final int DEFAULT_LIMIT = 10;
	private static final int MAX_LIMIT = 100;

	private final ToolContext ctx;

	ContributionsTool(ToolContext ctx) {
		this.ctx = ctx;
	}

	@Override
	public String name() {
		return "get_contributions";
	}

	/// A contribution with the reference of the contributor.
	private record Item(JsonObject ref, double amount) {
	}

	@Override
	public CallToolResult call(ToolCall call) {
		var args = call.args();
		var id = args.string("resultId").orElse(null);
		if (id == null)
			return ToolResults.error("a resultId is required");
		var groupBy = args.string("groupBy").orElse("process");
		int limit = Math.clamp(
			args.integer("limit", DEFAULT_LIMIT), 1, MAX_LIMIT);

		var r = ctx.results().withResult(id, result -> {
			var indicator = ResultIndicator.of(args, result);
			if (indicator.isError())
				return Response.<JsonObject>error(indicator.error());
			var refs = JsonRefs.of(ctx.db()).withLibraryFields(true);
			var items = itemsOf(result, indicator.value(), groupBy, refs);
			if (items.isError())
				return Response.<JsonObject>error(items.error());

			var obj = new JsonObject();
			obj.addProperty("resultId", id);
			obj.add("indicator", indicator.value().ref(ctx.db(), refs));
			obj.addProperty("groupBy", groupBy);
			rank(obj, items.value(), limit);
			return Response.of(obj);
		});
		return r.isError()
			? ToolResults.error(r.error())
			: ToolResults.json(r.value());
	}

	private Response<List<Item>> itemsOf(
		LcaResult result, ResultIndicator indicator,
		String groupBy, JsonRefs refs
	) {
		return switch (groupBy) {
			case "process" -> Response.of(processItems(
				techValuesOf(result, indicator), refs));
			case "location" -> Response.of(locationItems(
				techValuesOf(result, indicator), refs));
			case "flow" -> {
				if (!(indicator instanceof ResultIndicator.Impact(var impact)))
					yield Response.error(
						"groupBy=flow is only possible for impact categories");
				var items = new ArrayList<Item>();
				for (var v : result.getFlowImpactsOf(impact)) {
					var flow = v.enviFlow();
					var ref = refs.asRef(flow.flow());
					ref.addProperty("isInput", flow.isInput());
					if (flow.location() != null) {
						ref.add("flowLocation", refs.asRef(flow.location()));
					}
					items.add(new Item(ref, v.value()));
				}
				yield Response.of(items);
			}
			default -> Response.error("unknown groupBy value: " + groupBy
				+ "; use process, flow, or location");
		};
	}

	private static List<TechFlowValue> techValuesOf(
		LcaResult result, ResultIndicator indicator
	) {
		return switch (indicator) {
			case ResultIndicator.Impact(var impact) ->
				result.getDirectImpactValuesOf(impact);
			case ResultIndicator.Flow(var flow) ->
				result.getDirectFlowValuesOf(flow);
			case ResultIndicator.Costs() -> result.getDirectCostValues();
		};
	}

	private static List<Item> processItems(
		List<TechFlowValue> values, JsonRefs refs
	) {
		var items = new ArrayList<Item>(values.size());
		for (var v : values) {
			items.add(new Item(techFlowRef(v.techFlow(), refs), v.value()));
		}
		return items;
	}

	/// Returns a reference of the provider (process) of a technosphere flow
	/// with the name of the product (or waste) flow.
	static JsonObject techFlowRef(TechFlow techFlow, JsonRefs refs) {
		var ref = refs.asRef(techFlow.provider());
		if (techFlow.flow() != null) {
			ref.addProperty("product", techFlow.flow().name);
			ref.addProperty("productId", techFlow.flow().refId);
		}
		return ref;
	}

	private List<Item> locationItems(
		List<TechFlowValue> values, JsonRefs refs
	) {
		var sums = new HashMap<Long, Double>();
		for (var v : values) {
			var locId = v.techFlow().locationId();
			sums.merge(locId != null ? locId : 0L, v.value(), Double::sum);
		}
		var items = new ArrayList<Item>(sums.size());
		for (var e : sums.entrySet()) {
			JsonObject ref;
			var loc = e.getKey() != 0L
				? ctx.db().getDescriptor(Location.class, e.getKey())
				: null;
			if (loc != null) {
				ref = refs.asRef(loc);
			} else {
				ref = new JsonObject();
				ref.addProperty("name", "(no location)");
			}
			items.add(new Item(ref, e.getValue()));
		}
		return items;
	}

	/// Sorts the items by their absolute amount and adds the largest items,
	/// the rest, and the total with the shares to the given object.
	private static void rank(JsonObject obj, List<Item> items, int limit) {
		double total = 0;
		for (var item : items) {
			total += item.amount();
		}
		var sorted = new ArrayList<>(items);
		sorted.sort(Comparator.comparingDouble(
			(Item item) -> Math.abs(item.amount())).reversed());

		obj.addProperty("total", total);
		obj.addProperty("count", sorted.size());
		var array = new JsonArray();
		double rest = 0;
		int restCount = 0;
		for (int i = 0; i < sorted.size(); i++) {
			var item = sorted.get(i);
			if (i >= limit) {
				rest += item.amount();
				restCount++;
				continue;
			}
			var ref = item.ref();
			ref.addProperty("amount", item.amount());
			putShare(ref, item.amount(), total);
			array.add(ref);
		}
		obj.add("items", array);
		if (restCount > 0) {
			var others = new JsonObject();
			others.addProperty("count", restCount);
			others.addProperty("amount", rest);
			putShare(others, rest, total);
			obj.add("others", others);
		}
	}

	static void putShare(JsonObject obj, double amount, double total) {
		if (total == 0)
			return;
		// rounded to 0.01 %, which is precise enough for agents
		double share = Math.round(amount / total * 10_000) / 100.0;
		obj.addProperty("sharePercent", share);
	}
}
