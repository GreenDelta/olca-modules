package org.openlca.sd.interop;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.openlca.core.matrix.index.ImpactIndex;
import org.openlca.core.model.descriptors.ImpactDescriptor;
import org.openlca.core.results.LcaResult;
import org.openlca.sd.eqn.SimulationState;
import org.openlca.sd.model.Id;
import org.openlca.sd.model.SimSpecs;
import org.openlca.sd.model.Var;
import org.openlca.sd.model.cells.NumCell;

public class CoupledResult {

	private final SimSpecs simSpecs;
	private final Map<Id, Var> vars = new HashMap<>();
	private final List<Double> time = new ArrayList<>();

	private ImpactIndex impactIdx;
	private List<Double>[] impactResults;
	private final List<Double> costResults = new ArrayList<>();

	public CoupledResult(SimSpecs simSpecs) {
		this.simSpecs = Objects.requireNonNull(simSpecs);
	}

	public SimSpecs simSpecs() {
		return simSpecs;
	}

	public boolean hasImpactResults() {
		return impactIdx != null
				&& !impactIdx.isEmpty()
				&& impactResults != null;
	}

	public boolean hasCosts() {
		return !costResults.isEmpty();
	}

	public List<ImpactDescriptor> getImpactCategories() {
		if (impactIdx == null)
			return List.of();
		var iis = new ArrayList<ImpactDescriptor>();
		for (var i : impactIdx) {
			iis.add(i);
		}
		return iis;
	}

	public Collection<Var> vars() {
		return Collections.unmodifiableCollection(vars.values());
	}

	/// Returns the number of result entries of this result. A result entry is
	/// created for each successful simulation step.
	public int size() {
		return time.size();
	}

	public double[] timeLine() {
		if (time.isEmpty())
			return new double[0];
		var t = new double[time.size()];
		for (int i = 0; i < time.size(); i++) {
			var ti = time.get(i);
			t[i] = ti != null ? ti : 0;
		}
		return t;
	}

	public double[] impactResultsOf(ImpactDescriptor indicator) {
		if (indicator == null || impactIdx == null)
			return new double[time.size()];
		int i = impactIdx.of(indicator);
		if (i < 0 || i >= impactResults.length || impactResults[i] == null)
			return new double[time.size()];
		return arrayOf(impactResults[i]);
	}

	/// Returns the net costs of all product systems for each simulation step, in
	/// the reference currency of the database. Revenues are subtracted, so that
	/// the values can be negative.
	public double[] costResults() {
		return hasCosts()
			? arrayOf(costResults)
			: new double[time.size()];
	}

	private static double[] arrayOf(List<Double> list) {
		var array = new double[list.size()];
		for (int k = 0; k < list.size(); k++) {
			var v = list.get(k);
			array[k] = v == null ? 0 : v;
		}
		return array;
	}

	public double[] varResultsOf(Var variable) {
		if (variable == null)
			return new double[time.size()];
		var values = variable.values();
		int n = Math.min(values.size(), time.size());
		var array = new double[n];
		for (int k = 0; k < n; k++) {
			var v = values.get(k);
			if (v instanceof NumCell(double num)) {
				array[k] = num;
			}
		}
		return array;
	}

	void appendDispose(SimulationState state, List<LcaResult> rs) {
		if (state == null)
			return;
		time.add(state.time());
		if (rs != null) {
			appendImpacts(rs);
			appendCosts(rs);
			for (var r : rs) {
				r.dispose();
			}
		}
		for (var v : state.vars().values()) {
			vars.putIfAbsent(v.name(), v);
		}
	}

	private void appendCosts(List<LcaResult> rs) {
		double sum = 0;
		boolean hasCosts = false;
		for (var r : rs) {
			if (r.hasCosts()) {
				sum += r.getTotalCosts();
				hasCosts = true;
			}
		}
		if (hasCosts) {
			costResults.add(sum);
		}
	}

	@SuppressWarnings("unchecked")
	private void appendImpacts(List<LcaResult> rs) {
		if (impactIdx == null) {
			for (var r : rs) {
				if (r.hasImpacts()) {
					impactIdx = r.impactIndex();
					break;
				}
			}
		}
		if (impactIdx == null)
			return;

		var results = new double[impactIdx.size()];
		for (var r : rs) {
			if (!r.hasImpacts())
				continue;
			for (int i = 0; i < impactIdx.size(); i++) {
				var indicator = impactIdx.at(i);
				var value = r.getTotalImpactValueOf(indicator);
				results[i] += value;
			}
		}

		if (impactResults == null) {
			impactResults = new List[impactIdx.size()];
		}
		for (int i = 0; i < impactIdx.size(); i++) {
			if (impactResults[i] == null) {
				impactResults[i] = new ArrayList<>();
			}
			impactResults[i].add(results[i]);
		}
	}

}
