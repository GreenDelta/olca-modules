package org.openlca.core.results.agroups;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntToDoubleFunction;

import org.openlca.core.matrix.format.HashPointMatrix;
import org.openlca.core.matrix.index.TechIndex;
import org.openlca.core.matrix.solvers.MatrixSolver;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.results.LcaResult;
import org.openlca.core.results.providers.ResultProvider;
import org.slf4j.LoggerFactory;

/// Contains the weights `w[g, i]` with which the total intensities of the
/// grouped providers `i` contribute to the result of an analysis group `g`:
///
/// ```
/// r[g] = sum(w[g, i] * intensity[i] for i in grouped providers)
/// ```
///
/// When following the supply paths from the reference process upstream, a
/// grouped process always belongs to its own group, and a process without a
/// group inherits the group of its consumer. Thus, a path is split into
/// segments and a new segment starts at each process that is assigned to
/// another group. The weight `w[g, i]` is the amount of `i` that enters the
/// segments of `g` (which is only possible if `i` is assigned to `g`) minus the
/// amount of `i` that is directly required by the segments of `g`.
///
/// The weights are calculated from the *core* of the system. These are the
/// providers over which a grouped provider can be reached from the reference
/// process, including the grouped providers. Everything outside the core is
/// already contained in the total intensities. With the technology matrix `K`
/// of the core and the demand `f`, the weights are calculated as follows:
///
/// ```
/// K * y = f
/// K' = K, but with zeros in the rows of grouped providers, except for the diagonal
/// t[g, i] = K[i, i] * y[i] if i is assigned to g, else 0
/// K' * x[g] = t[g]
/// w[g] = K * x[g]
/// ```
///
/// `K'` only passes demands on to providers without a group, so that `x[g]` are
/// the scaling factors of the segments of `g`, including all loops. The weights
/// of all groups sum up to `f`, so that the results of the groups sum up to the
/// total result.
///
/// Note that the scaling factors `y` of the core need to be calculated from `K`
/// and cannot be taken from the result: links within libraries are not part of
/// the links of the product system. Such deliveries stay in the group of the
/// consumer, but they would be contained in the scaling factors of the result.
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

		private final ProductSystem system;
		private final GroupMap groups;
		private final ResultProvider provider;
		private final TechIndex techIdx;
		private final double demand;
		private final int refIdx;
		private final long refId;

		private Builder(ProductSystem system, LcaResult result, GroupMap groups) {
			this.system = system;
			this.groups = groups;
			this.provider = result.provider();
			this.techIdx = result.techIndex();
			var ref = result.demand().techFlow();
			this.demand = result.demand().value();
			this.refIdx = techIdx.of(ref);
			this.refId = ref.providerId();
		}

		SegmentWeights build() {
			var consumers = consumersOfReachable();
			var core = coreOf(consumers);
			int n = core.length;

			var log = LoggerFactory.getLogger(getClass());
			log.info("calculate analysis groups with a core matrix of size {}", n);

			// build the matrices K and K'
			var positions = new HashMap<Integer, Integer>();
			for (int pos = 0; pos < n; pos++) {
				positions.put(core[pos], pos);
			}
			var matrix = new HashPointMatrix(n, n);
			var segmentMatrix = new HashPointMatrix(n, n);
			for (int row = 0; row < n; row++) {
				int i = core[row];
				double diag = provider.techValueOf(i, i);
				matrix.set(row, row, diag);
				segmentMatrix.set(row, row, diag);
				boolean isGrouped = groupOf(i) != null;
				for (int j : consumers.get(i)) {
					if (i == j)
						continue;
					// all consumers of a core provider are also in the core
					int col = positions.get(j);
					double value = provider.techValueOf(i, j);
					matrix.set(row, col, value);
					if (!isGrouped) {
						segmentMatrix.set(row, col, value);
					}
				}
			}

			// calculate the scaling factors y of the core
			var f = new double[n];
			f[positions.get(refIdx)] = demand;
			var y = solve(matrix, List.of(f)).getFirst();

			// collect the deliveries t of the grouped providers
			var deliveries = new LinkedHashMap<String, double[]>();
			var grouped = new ArrayList<Integer>();
			for (int pos = 0; pos < n; pos++) {
				var group = groupOf(core[pos]);
				if (group == null)
					continue;
				grouped.add(pos);
				deliveries.computeIfAbsent(group, _ -> new double[n])[pos]
					= matrix.get(pos, pos) * y[pos];
			}

			// calculate the weights; they are zero for providers without a group
			var segments = solve(segmentMatrix, deliveries.values());
			var weights = new HashMap<String, double[]>();
			int next = 0;
			for (var group : deliveries.keySet()) {
				var w = matrix.multiply(segments.get(next));
				weights.put(group, grouped.stream()
					.mapToDouble(pos -> w[pos])
					.toArray());
				next++;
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

		/// Follows the links from the reference process and returns the matrix
		/// indices of the direct consumers for each provider that is reachable.
		/// The consumers are also reachable.
		private Map<Integer, List<Integer>> consumersOfReachable() {

			// using sets removes double links; their sum is in the matrix
			var links = new HashMap<Long, Set<Integer>>();
			for (var link : system.processLinks) {
				var techFlow = techIdx.getProvider(link.providerId, link.flowId);
				if (techFlow == null)
					continue;
				links.computeIfAbsent(link.processId, _ -> new LinkedHashSet<>())
					.add(techIdx.of(techFlow));
			}

			var consumers = new HashMap<Integer, List<Integer>>();
			consumers.put(refIdx, new ArrayList<>());
			var queue = new ArrayDeque<Integer>();
			queue.add(refIdx);
			while (!queue.isEmpty()) {
				int j = queue.poll();
				var providers = links.getOrDefault(
					techIdx.at(j).providerId(), Collections.emptySet());
				for (int i : providers) {
					var list = consumers.get(i);
					if (list == null) {
						list = new ArrayList<>();
						consumers.put(i, list);
						queue.add(i);
					}
					list.add(j);
				}
			}
			return consumers;
		}

		/// Returns the matrix indices of the providers of the core: all reachable
		/// providers that are grouped and their direct and indirect consumers.
		private int[] coreOf(Map<Integer, List<Integer>> consumers) {
			var core = new LinkedHashSet<Integer>();
			var queue = new ArrayDeque<Integer>();
			for (int i : consumers.keySet()) {
				if (groupOf(i) != null) {
					core.add(i);
					queue.add(i);
				}
			}
			while (!queue.isEmpty()) {
				for (int j : consumers.get(queue.poll())) {
					if (core.add(j)) {
						queue.add(j);
					}
				}
			}
			return core.stream().mapToInt(Integer::intValue).toArray();
		}

		/// Solves the system of linear equations for each of the given vectors.
		private List<double[]> solve(
			HashPointMatrix matrix, Collection<double[]> vectors
		) {
			var factorization = MatrixSolver.get().factorize(matrix);
			try {
				var solutions = new ArrayList<double[]>(vectors.size());
				for (var b : vectors) {
					var x = factorization.solve(b);
					// native solvers may not raise an error for singular matrices
					for (double xi : x) {
						if (!Double.isFinite(xi))
							throw new ArithmeticException(
								"failed to calculate the analysis groups:"
									+ " the system has no finite solution");
					}
					solutions.add(x);
				}
				return solutions;
			} finally {
				factorization.dispose();
			}
		}
	}
}
