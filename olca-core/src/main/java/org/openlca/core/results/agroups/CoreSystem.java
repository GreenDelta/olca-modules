package org.openlca.core.results.agroups;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.openlca.core.matrix.format.HashPointMatrix;
import org.openlca.core.matrix.index.TechIndex;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.results.LcaResult;
import org.openlca.core.results.providers.ResultProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// The core of a product system from which the weights of the analysis groups
/// are calculated. See the description of [SegmentWeights] for the definition
/// of the core and the matrices `K` and `K'`.
///
/// @param indices  the matrix indices of the core providers in the full system
/// @param groups   the groups of the core providers; `null` for providers
///                 without a group
/// @param refPos   the position of the reference process in the core
/// @param matrix   the technology matrix `K` of the core
/// @param segments the segment matrix `K'`
record CoreSystem(
	int[] indices,
	String[] groups,
	int refPos,
	HashPointMatrix matrix,
	HashPointMatrix segments
) {

	static CoreSystem of(
		ProductSystem system, LcaResult result, GroupMap groups
	) {
		return new Builder(system, result, groups).build();
	}

	/// Returns the number of providers in the core.
	int size() {
		return indices.length;
	}

	private static class Builder {

		private final Logger log = LoggerFactory.getLogger(getClass());

		private final ProductSystem system;
		private final GroupMap groups;
		private final ResultProvider result;
		private final TechIndex techIdx;
		private final int refIdx;
		private final long refId;

		private Builder(ProductSystem system, LcaResult result, GroupMap groups) {
			this.system = system;
			this.groups = groups;
			this.result = result.provider();
			this.techIdx = result.techIndex();
			var ref = result.demand().techFlow();
			this.refIdx = techIdx.of(ref);
			this.refId = ref.providerId();
		}

		CoreSystem build() {

			// construct the core
			var graph = reachableSubGraph();
			var core = coreOf(graph);
			int n = core.length;
			log.info("calculate analysis groups with a core matrix of size {}", n);

			// coreIdx: maps the matrix positions of the technology matrix to the
			// respective positions of the core matrix
			var coreIdx = new HashMap<Integer, Integer>();
			var coreGroups = new String[n];
			for (int pos = 0; pos < n; pos++) {
				coreIdx.put(core[pos], pos);
				coreGroups[pos] = groupOf(core[pos]);
			}

			// construct the core matrix K and the segment matrix K'
			var coreMatrix = new HashPointMatrix(n, n);
			var segmentMatrix = new HashPointMatrix(n, n);
			for (int row = 0; row < n; row++) {
				int provider = core[row];
				double diag = result.techValueOf(provider, provider);
				coreMatrix.set(row, row, diag);
				segmentMatrix.set(row, row, diag);
				boolean isGrouped = coreGroups[row] != null;

				for (int process : graph.get(provider)) {
					if (provider == process)
						continue;
					// all linked processes of a core provider are also in the core
					int col = coreIdx.get(process);
					double value = result.techValueOf(provider, process);
					coreMatrix.set(row, col, value);
					if (!isGrouped) {
						segmentMatrix.set(row, col, value);
					}
				}
			}

			return new CoreSystem(
				core, coreGroups, coreIdx.get(refIdx), coreMatrix, segmentMatrix);
		}

		/// Returns the group to which the provider with the given matrix index is
		/// assigned, or `null` if it has no group. The reference process always
		/// belongs to the top group.
		private String groupOf(int idx) {
			long pid = techIdx.at(idx).providerId();
			return pid == refId
				? groups.top()
				: groups.map().get(pid);
		}

		/// Returns the sub-graph that is reachable from the reference process. It
		/// maps the matrix index of each reachable provider to the matrix indices
		/// of its directly linked processes, which are also reachable then.
		private Map<Integer, List<Integer>> reachableSubGraph() {

			// using sets removes double links;
			// process-id -> matrix indices of its providers
			var providerMap = new HashMap<Long, Set<Integer>>();
			for (var link : system.processLinks) {
				var techFlow = techIdx.getProvider(link.providerId, link.flowId);
				if (techFlow == null)
					continue;
				providerMap
					.computeIfAbsent(link.processId, _ -> new LinkedHashSet<>())
					.add(techIdx.of(techFlow));
			}

			// matrix index of provider -> matrix indices of linked processes
			var graph = new HashMap<Integer, List<Integer>>();
			graph.put(refIdx, new ArrayList<>()); // indicates "visited"
			var queue = new ArrayDeque<Integer>();
			queue.add(refIdx);
			while (!queue.isEmpty()) {
				int j = queue.poll();
				var providers = providerMap.getOrDefault(
					techIdx.at(j).providerId(), Collections.emptySet());
				for (int i : providers) {
					var list = graph.get(i);
					if (list == null) {
						list = new ArrayList<>();
						graph.put(i, list);
						queue.add(i);
					}
					list.add(j);
				}
			}
			return graph;
		}

		/// Returns the matrix indices of the providers of the core: all reachable
		/// providers that are grouped and all intermediate processes between these
		/// providers and the reference process.
		private int[] coreOf(Map<Integer, List<Integer>> graph) {
			var core = new LinkedHashSet<Integer>();
			var queue = new ArrayDeque<Integer>();
			for (int provider : graph.keySet()) {
				if (groupOf(provider) != null) {
					core.add(provider);
					queue.add(provider);
				}
			}
			while (!queue.isEmpty()) {
				for (int process : graph.get(queue.poll())) {
					if (core.add(process)) {
						queue.add(process);
					}
				}
			}
			return core.stream().mapToInt(Integer::intValue).toArray();
		}
	}
}
