package org.openlca.core.results.agroups;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntToDoubleFunction;

import org.openlca.core.matrix.format.HashPointMatrix;
import org.openlca.core.matrix.index.TechIndex;
import org.openlca.core.matrix.solvers.Factorization;
import org.openlca.core.matrix.solvers.MatrixSolver;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.results.LcaResult;
import org.openlca.core.results.providers.ResultProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Contains the weights `w[g, i]` with which the total intensities of the
/// grouped providers `i` contribute to the result of an analysis group `g`:
///
/// ```
/// r[g] = sum(w[g, i] * intensity[i] for i in grouped providers)
/// ```
///
/// The links of the product system span a tree: its root is the reference
/// process, and the children of a node are the providers that are linked to the
/// process of that node. A process occurs in this tree once for each path that
/// leads to it; with loops, the tree is infinite. When descending from the root
/// to the processes that are marked with a group, each node on these paths is
/// assigned to a group: the reference process is always in the top group, a
/// marked process is in its own group, and every other process is in the group
/// of its parent node. This divides the tree into segments of connected nodes
/// that belong to the same group.
///
/// On each path, a segment starts with a grouped process and ends before the
/// next process of another group, with which the next segment starts. The total
/// result of a process contains everything below it. Thus, the result of a
/// segment is the total result of its first process minus the total results of
/// the processes with which the next segments start. For a grouped provider
/// `i`, the weight `w[g, i]` is therefore:
///
/// - if `i` is in `g`: the amount of `i` with which the segments of `g` start
/// - if `i` is in another group: minus the amount of `i` with which the next
///   segments start directly below the segments of `g`
///
/// This tree is never constructed. Instead, the weights are calculated from the
/// *core* of the system. These are the providers over which a grouped provider
/// can be reached from the reference process, including the grouped providers.
/// Everything outside the core is already contained in the total intensities.
/// With the technology matrix `K` of the core and the demand `f`, the weights
/// are calculated as follows:
///
/// ```
/// K * s = f
/// K' = K, but with zeros in the rows of grouped providers, except for the diagonal
/// t[g, i] = K[i, i] * s[i] if i is assigned to g, else 0
/// K' * s[g] = t[g]
/// w[g] = K * s[g]
/// ```
///
/// `K'` only passes demands on to providers without a group, so that `s[g]` are
/// the scaling factors of the segments of `g`, including all loops. The weights
/// of all groups sum up to `f`, so that the results of the groups sum up to the
/// total result.
///
/// Note that the scaling factors `s` of the core need to be calculated from `K`
/// and cannot be taken from the result: links within libraries are not part of
/// the links of the product system. Such deliveries stay in the group of the
/// process that requires them, but they would be contained in the scaling
/// factors of the result.
class SegmentWeights {

	private final String top;
	/// The matrix indices of the grouped providers.
	private final int[] indices;
	/// The weights of the groups; in the same order as the indices.
	private final Map<String, double[]> weights;

	private SegmentWeights(
		String top, int[] indices, Map<String, double[]> weights
	) {
		this.top = top;
		this.indices = indices;
		this.weights = weights;
	}

	static SegmentWeights of(
		ProductSystem system, LcaResult result, GroupMap groups
	) {
		return new Builder(system, result, groups).build();
	}

	/// Calculates the group results for the given intensities. The top group is
	/// always contained in the returned map, other groups only if there is a
	/// contribution.
	Map<String, Double> apply(IntToDoubleFunction intensity) {
		var intensities = new double[indices.length];
		for (int k = 0; k < indices.length; k++) {
			intensities[k] = intensity.applyAsDouble(indices[k]);
		}

		var map = new HashMap<String, Double>();
		map.put(top, 0.0);
		weights.forEach((group, w) -> {
			double sum = 0;
			boolean contributes = false;
			for (int k = 0; k < w.length; k++) {
				double v = w[k] * intensities[k];
				if (v == 0)
					continue;
				contributes = true;
				sum += v;
			}
			if (contributes) {
				map.put(group, sum);
			}
		});
		return map;
	}

	private static class Builder {

		private final Logger log = LoggerFactory.getLogger(getClass());

		private final ProductSystem system;
		private final GroupMap groups;
		private final ResultProvider result;
		private final TechIndex techIdx;
		private final double demand;
		private final int refIdx;
		private final long refId;

		private Builder(ProductSystem system, LcaResult result, GroupMap groups) {
			this.system = system;
			this.groups = groups;
			this.result = result.provider();
			this.techIdx = result.techIndex();
			var ref = result.demand().techFlow();
			this.demand = result.demand().value();
			this.refIdx = techIdx.of(ref);
			this.refId = ref.providerId();
		}

		SegmentWeights build() {

			// construct the core
			var graph = reachableSubGraph();
			var core = coreOf(graph);
			int n = core.length;
			log.info("calculate analysis groups with a core matrix of size {}", n);

			// coreIdx: maps the matrix positions of the technology matrix to the
			// respective positions of the core matrix
			var coreIdx = new HashMap<Integer, Integer>();
			for (int pos = 0; pos < n; pos++) {
				coreIdx.put(core[pos], pos);
			}

			// construct the core matrix K and the segment matrix K'
			var coreMatrix = new HashPointMatrix(n, n);
			var segmentMatrix = new HashPointMatrix(n, n);
			for (int row = 0; row < n; row++) {
				int provider = core[row];
				double diag = result.techValueOf(provider, provider);
				coreMatrix.set(row, row, diag);
				segmentMatrix.set(row, row, diag);
				boolean isGrouped = groupOf(provider) != null;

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

			// calculate the scaling factors s of the core
			var f = new double[n];
			f[coreIdx.get(refIdx)] = demand;
			var s = solve(coreMatrix, f);

			// collect the total requirements t of the grouped providers
			var requirements = new HashMap<String, double[]>();
			var grouped = new ArrayList<Integer>();
			for (int pos = 0; pos < n; pos++) {
				var group = groupOf(core[pos]);
				if (group == null)
					continue;
				grouped.add(pos);
				requirements.computeIfAbsent(group, _ -> new double[n])[pos]
					= coreMatrix.get(pos, pos) * s[pos];
			}

			// calculate the weights; they are zero for providers without a group
			var weights = new HashMap<String, double[]>();
			var factorization = MatrixSolver.get().factorize(segmentMatrix);
			try {
				for (var e : requirements.entrySet()) {
					var sg = solve(factorization, e.getValue());
					var w = coreMatrix.multiply(sg);
					weights.put(e.getKey(), grouped.stream()
						.mapToDouble(pos -> w[pos])
						.toArray());
				}
			} finally {
				factorization.dispose();
			}

			var indices = grouped.stream()
				.mapToInt(pos -> core[pos])
				.toArray();
			return new SegmentWeights(groups.top(), indices, weights);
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

		/// Solves `A * x = b` for the given matrix `A`.
		private double[] solve(HashPointMatrix matrix, double[] b) {
			var factorization = MatrixSolver.get().factorize(matrix);
			try {
				return solve(factorization, b);
			} finally {
				factorization.dispose();
			}
		}

		/// Solves `A * x = b` for the given factorization of `A`.
		private double[] solve(Factorization factorization, double[] b) {
			var x = factorization.solve(b);
			// native solvers may not raise an error for singular matrices
			for (double xi : x) {
				if (!Double.isFinite(xi))
					throw new ArithmeticException(
						"failed to calculate the analysis groups:"
							+ " the system has no finite solution");
			}
			return x;
		}
	}
}
