package org.openlca.mcp.tools;

import java.util.ArrayList;
import java.util.Objects;

import org.openlca.core.database.CurrencyDao;
import org.openlca.core.database.IDatabase;
import org.openlca.core.matrix.index.EnviFlow;
import org.openlca.core.model.descriptors.ImpactDescriptor;
import org.openlca.core.results.LcaResult;
import org.openlca.core.results.UpstreamTree;
import org.openlca.core.services.Response;
import org.openlca.jsonld.output.JsonRefs;

import com.google.gson.JsonObject;

/// The indicator of a contribution or upstream analysis: an impact category,
/// an elementary flow of the inventory, or the costs. It is selected by the
/// arguments `impactCategoryId`, `flowId` (with optional `flowLocationId` and
/// `isInput`), or `costs=true`.
sealed interface ResultIndicator {

	record Impact(ImpactDescriptor impact) implements ResultIndicator {
	}

	record Flow(EnviFlow flow) implements ResultIndicator {
	}

	record Costs() implements ResultIndicator {
	}

	/// Selects the indicator from the arguments of a tool call.
	static Response<ResultIndicator> of(ToolArgs args, LcaResult result) {
		var impactId = args.string("impactCategoryId").orElse(null);
		var flowId = args.string("flowId").orElse(null);
		boolean costs = args.bool("costs", false);
		int count = (impactId != null ? 1 : 0)
			+ (flowId != null ? 1 : 0)
			+ (costs ? 1 : 0);
		if (count != 1)
			return Response.error("exactly one of impactCategoryId, flowId, or "
				+ "costs=true is required");

		if (costs) {
			return result.hasCosts()
				? Response.of(new Costs())
				: Response.error("the result has no costs; calculate with "
				+ "withCosts=true");
		}

		if (impactId != null) {
			if (!result.hasImpacts())
				return Response.error("the result has no impact assessment "
					+ "results; calculate with an impactMethodId");
			for (var impact : result.impactIndex()) {
				if (Objects.equals(impact.refId, impactId))
					return Response.of(new Impact(impact));
			}
			return Response.error(
				"the result has no impact category with @id=" + impactId);
		}

		if (!result.hasEnviFlows())
			return Response.error("the result has no inventory flows");
		var locationId = args.string("flowLocationId").orElse(null);
		var isInput = args.string("isInput").isPresent()
			? args.bool("isInput", false)
			: null;
		var matches = new ArrayList<EnviFlow>();
		for (var f : result.enviIndex()) {
			if (f.flow() == null || !Objects.equals(f.flow().refId, flowId))
				continue;
			if (locationId != null && (f.location() == null
				|| !Objects.equals(f.location().refId, locationId)))
				continue;
			if (isInput != null && f.isInput() != isInput)
				continue;
			matches.add(f);
		}
		if (matches.isEmpty())
			return Response.error(
				"the inventory of the result has no flow with @id=" + flowId);
		if (matches.size() > 1) {
			var options = new StringBuilder();
			for (var m : matches) {
				options.append("\n- isInput=").append(m.isInput());
				if (m.location() != null) {
					options.append(", flowLocationId=").append(m.location().refId)
						.append(" (").append(m.location().name).append(")");
				}
			}
			return Response.error("the flow occurs more than once in the "
				+ "inventory; select one with flowLocationId or isInput:" + options);
		}
		return Response.of(new Flow(matches.getFirst()));
	}

	/// Returns a reference of the indicator with its unit.
	default JsonObject ref(IDatabase db, JsonRefs refs) {
		return switch (this) {
			case Impact(var impact) -> refs.asRef(impact);
			case Flow(var flow) -> {
				var ref = refs.asRef(flow.flow());
				ref.addProperty("isInput", flow.isInput());
				if (flow.location() != null) {
					ref.add("flowLocation", refs.asRef(flow.location()));
				}
				yield ref;
			}
			case Costs() -> {
				var ref = new JsonObject();
				ref.addProperty("name", "Costs");
				var currency = new CurrencyDao(db).getReferenceCurrency();
				if (currency != null) {
					ref.addProperty("refUnit", currency.code != null
						? currency.code
						: currency.name);
				}
				yield ref;
			}
		};
	}

	/// Creates the upstream tree of this indicator.
	default UpstreamTree upstreamTreeOf(LcaResult result) {
		return switch (this) {
			case Impact(var impact) -> UpstreamTree.of(result.provider(), impact);
			case Flow(var flow) -> UpstreamTree.of(result.provider(), flow);
			case Costs() -> UpstreamTree.costsOf(result.provider());
		};
	}
}
