package org.openlca.mcp.tools;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import org.openlca.commons.Strings;
import org.openlca.core.database.CurrencyDao;
import org.openlca.core.database.IDatabase;
import org.openlca.core.matrix.NwSetTable;
import org.openlca.core.model.CalculationSetup;
import org.openlca.core.model.RootEntity;
import org.openlca.core.results.EnviFlowValue;
import org.openlca.core.results.ImpactValue;
import org.openlca.core.results.LcaResult;
import org.openlca.core.services.ResultState;
import org.openlca.jsonld.Json;
import org.openlca.jsonld.output.JsonRefs;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/// Encodes calculation results in a compact JSON format for agents: data set
/// references with name, category, and reference unit, and the values.
final class ResultJson {

	private final IDatabase db;
	private final JsonRefs refs;

	ResultJson(IDatabase db) {
		this.db = db;
		this.refs = JsonRefs.of(db).withLibraryFields(true);
	}

	/// Encodes the info and state of a result.
	JsonObject info(ResultStore.Info info, ResultState state) {
		var obj = new JsonObject();
		obj.addProperty("resultId", info.id());
		obj.addProperty("state", stateOf(state));
		if (state instanceof ResultState.Failed failed) {
			obj.addProperty("error", failed.error());
		}
		var setup = info.setup();
		obj.add("target", refOf((RootEntity) setup.target()));
		if (setup.impactMethod() != null) {
			obj.add("impactMethod", refOf(setup.impactMethod()));
		}
		if (setup.nwSet() != null) {
			obj.addProperty("nwSet", setup.nwSet().name);
		}
		obj.addProperty("amount", setup.amount());
		if (setup.unit() != null) {
			obj.addProperty("unit", setup.unit().name);
		}
		if (setup.allocation() != null) {
			obj.addProperty("allocation", setup.allocation().name());
		}
		obj.addProperty("withCosts", setup.hasCosts());
		long now = System.currentTimeMillis();
		obj.addProperty("ageSeconds", (now - info.created()) / 1000);
		obj.addProperty("idleSeconds", (now - info.lastAccess()) / 1000);
		return obj;
	}

	static String stateOf(ResultState state) {
		return switch (state) {
			case ResultState.Ready _ -> "ready";
			case ResultState.Scheduled _ -> "running";
			case ResultState.Failed _ -> "failed";
			case ResultState.Empty _ -> "disposed";
		};
	}

	private JsonObject refOf(RootEntity e) {
		var ref = Json.asRef(e);
		return ref != null ? ref : new JsonObject();
	}

	/// Encodes the total impact results.
	JsonArray impacts(List<ImpactValue> values) {
		var array = new JsonArray();
		for (var v : values) {
			var obj = refs.asRef(v.impact());
			obj.addProperty("amount", v.value());
			array.add(obj);
		}
		return array;
	}

	/// Encodes the normalized or weighted impact results.
	JsonArray nwImpacts(
		LcaResult result, CalculationSetup setup, boolean weighted
	) {
		if (setup.nwSet() == null || !result.hasImpacts())
			return new JsonArray();
		var factors = NwSetTable.of(db, setup.nwSet());
		var impacts = result.getTotalImpacts();
		var values = weighted
			? factors.apply(impacts)
			: factors.normalize(impacts);
		var array = impacts(values);
		if (weighted && Strings.isNotBlank(setup.nwSet().weightedScoreUnit)) {
			for (var e : array) {
				e.getAsJsonObject().addProperty(
					"refUnit", setup.nwSet().weightedScoreUnit);
			}
		}
		return array;
	}

	/// Encodes the total costs (net costs) in the reference currency.
	JsonObject costs(LcaResult result) {
		var obj = new JsonObject();
		obj.addProperty("amount", result.getTotalCosts());
		var currency = new CurrencyDao(db).getReferenceCurrency();
		if (currency != null) {
			obj.addProperty("currency", currency.code != null
				? currency.code
				: currency.name);
		}
		return obj;
	}

	/// Encodes the total inventory results, sorted by their absolute values.
	///
	/// @param direction `input`, `output`, or `null` for both
	/// @param query     terms that must occur in the flow name, or `null`
	/// @param limit     the maximum number of flows
	JsonObject flows(
		LcaResult result, String direction, String query, int limit
	) {
		var terms = Strings.isBlank(query)
			? List.<String>of()
			: List.of(query.toLowerCase(Locale.ROOT).split("\\s+"));
		var matches = new ArrayList<EnviFlowValue>();
		for (var v : result.getTotalFlows()) {
			var flow = v.enviFlow();
			if ("input".equals(direction) && !flow.isInput())
				continue;
			if ("output".equals(direction) && flow.isInput())
				continue;
			if (!terms.isEmpty()) {
				var name = flow.flow() != null && flow.flow().name != null
					? flow.flow().name.toLowerCase(Locale.ROOT)
					: "";
				if (!terms.stream().allMatch(name::contains))
					continue;
			}
			matches.add(v);
		}
		matches.sort(Comparator.comparingDouble(
			(EnviFlowValue v) -> Math.abs(v.value())).reversed());

		var items = new JsonArray();
		for (int i = 0; i < matches.size() && i < limit; i++) {
			var v = matches.get(i);
			var flow = v.enviFlow();
			var obj = refs.asRef(flow.flow());
			obj.addProperty("isInput", flow.isInput());
			if (flow.location() != null) {
				obj.add("flowLocation", refs.asRef(flow.location()));
			}
			obj.addProperty("amount", v.value());
			items.add(obj);
		}
		var obj = new JsonObject();
		obj.addProperty("total", matches.size());
		obj.add("items", items);
		return obj;
	}
}
