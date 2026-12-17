package org.openlca.core.results.agroups;

import java.util.Collections;
import java.util.Map;

import org.openlca.core.matrix.index.EnviFlow;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.model.descriptors.ImpactDescriptor;
import org.openlca.core.results.LcaResult;
import org.openlca.core.results.providers.ResultProvider;

public class AnalysisGroupResult {

	private final LcaResult result;
	private final SegmentWeights weights;

	private AnalysisGroupResult(LcaResult result, SegmentWeights weights) {
		this.result = result;
		this.weights = weights;
	}

	public static AnalysisGroupResult of(ProductSystem system, LcaResult result) {
		if (system == null
				|| system.analysisGroups.isEmpty()
				|| result == null)
			return new AnalysisGroupResult(result, null);

		var groups = GroupMap.of(result, system.analysisGroups);
		if (groups.isEmpty())
			return new AnalysisGroupResult(result, null);
		var weights = SegmentWeights.of(system, result, groups);
		return new AnalysisGroupResult(result, weights);
	}

	public static AnalysisGroupResult empty() {
		return new AnalysisGroupResult(null, null);
	}

	/// Returns `true` if there are no analysis groups or if there is no result. It
	/// returns `false` if groups are defined but none of their processes can be
	/// reached in the system; everything belongs to the top group then.
	public boolean isEmpty() {
		return weights == null;
	}

	public Map<String, Double> getResultsOf(ImpactDescriptor impact) {
		if (isEmpty() || !result.hasImpacts())
			return Collections.emptyMap();
		int impactPos = result.impactIndex().of(impact);
		if (impactPos < 0)
			return Collections.emptyMap();
		var r = result.provider();
		return weights.apply(index -> r.totalImpactOfOne(impactPos, index));
	}

	public Map<String, Double> getResultsOf(EnviFlow flow) {
		if (isEmpty() || !result.hasEnviFlows())
			return Collections.emptyMap();
		int flowPos = result.enviIndex().of(flow);
		if (flowPos < 0)
			return Collections.emptyMap();
		var r = result.provider();
		return weights.apply(index -> ResultProvider.flowValueView(
				flow, r.totalFlowOfOne(flowPos, index)));
	}

	public Map<String, Double> getCostResults() {
		if (isEmpty() || !result.hasCosts())
			return Collections.emptyMap();
		var r = result.provider();
		return weights.apply(r::totalCostsOfOne);
	}

	public Map<String, Double> getAddedValueResults() {
		if (isEmpty() || !result.hasCosts())
			return Collections.emptyMap();
		var r = result.provider();
		return weights.apply(index -> -r.totalCostsOfOne(index));
	}
}
