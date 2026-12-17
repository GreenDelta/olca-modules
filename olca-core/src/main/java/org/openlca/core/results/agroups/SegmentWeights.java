package org.openlca.core.results.agroups;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntToDoubleFunction;

import org.openlca.core.matrix.format.HashPointMatrix;
import org.openlca.core.matrix.solvers.Factorization;
import org.openlca.core.matrix.solvers.MatrixSolver;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.results.LcaResult;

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
/// the scaling factors of the segments of `g`, including all loops. For the
/// providers without a group, `w[g]` is zero, as they are only supplied within
/// the segments. The weights of all groups sum up to `f`, so that the results
/// of the groups sum up to the total result.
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
		var core = CoreSystem.of(system, result, groups);
		int n = core.size();

		// calculate the scaling factors s of the core
		var f = new double[n];
		f[core.refPos()] = result.demand().value();
		var s = solve(core.matrix(), f);

		// collect the total requirements t of the grouped providers
		var requirements = new HashMap<String, double[]>();
		var grouped = new ArrayList<Integer>();
		for (int pos = 0; pos < n; pos++) {
			var group = core.groups()[pos];
			if (group == null)
				continue;
			grouped.add(pos);
			requirements.computeIfAbsent(group, _ -> new double[n])[pos]
				= core.matrix().get(pos, pos) * s[pos];
		}

		// calculate the weights w[g]
		var weights = new HashMap<String, double[]>();
		var factorization = MatrixSolver.get().factorize(core.segments());
		try {
			for (var e : requirements.entrySet()) {
				var sg = solve(factorization, e.getValue());
				var w = core.matrix().multiply(sg);
				weights.put(e.getKey(), grouped.stream()
					.mapToDouble(pos -> w[pos])
					.toArray());
			}
		} finally {
			factorization.dispose();
		}

		var indices = grouped.stream()
			.mapToInt(pos -> core.indices()[pos])
			.toArray();
		return new SegmentWeights(groups.top(), indices, weights);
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

	/// Solves `A * x = b` for the given matrix `A`.
	private static double[] solve(HashPointMatrix matrix, double[] b) {
		var factorization = MatrixSolver.get().factorize(matrix);
		try {
			return solve(factorization, b);
		} finally {
			factorization.dispose();
		}
	}

	/// Solves `A * x = b` for the given factorization of `A`.
	private static double[] solve(Factorization factorization, double[] b) {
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
