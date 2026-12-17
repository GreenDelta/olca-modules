package org.openlca.core.results.agroups;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.Test;
import org.openlca.core.matrix.Demand;
import org.openlca.core.matrix.MatrixData;
import org.openlca.core.matrix.format.DenseMatrix;
import org.openlca.core.matrix.index.EnviFlow;
import org.openlca.core.matrix.index.EnviIndex;
import org.openlca.core.matrix.index.TechFlow;
import org.openlca.core.matrix.index.TechIndex;
import org.openlca.core.model.AnalysisGroup;
import org.openlca.core.model.FlowType;
import org.openlca.core.model.Process;
import org.openlca.core.model.ProcessLink;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.model.descriptors.FlowDescriptor;
import org.openlca.core.model.descriptors.ProcessDescriptor;
import org.openlca.core.results.LcaResult;
import org.openlca.core.results.providers.ResultProviders;
import org.openlca.core.results.providers.SolverContext;

/// Compares the results of analysis groups in random systems with the results
/// of a simple, stepwise expansion of the supply paths. The systems contain
/// loops, nested groups, processes with multiple products, and waste
/// treatments. They are directly created in memory, without a database.
public class AnalysisGroupPathTest {

	@Test
	public void testRandomSystems() {
		var random = new Random(42);
		int nested = 0;
		for (int i = 0; i < 500; i++) {
			var system = RandomSystem.create(random);
			var expected = system.expandPaths();
			if (expected.size() > 2) {
				nested++;
			}
			system.check("system " + i, expected);
		}
		// make sure that we tested enough interesting cases
		assertTrue(nested > 100);
	}

	/// Creates a system with n processes with the IDs 1..n where the first
	/// product of process 1 is the reference product.
	private record RandomSystem(
		TechIndex techIndex,
		double[][] a,
		double[] b,
		double demand,
		ProductSystem system,
		Map<Long, String> groups
	) {

		static RandomSystem create(Random random) {

			// create the processes; some of them have 2 products
			int processCount = 3 + random.nextInt(8);
			var techIndex = new TechIndex();
			for (int pid = 1; pid <= processCount; pid++) {
				int products = random.nextInt(4) == 0 ? 2 : 1;
				for (int k = 0; k < products; k++) {
					boolean isWaste = random.nextInt(4) == 0;
					techIndex.add(techFlowOf(pid, 100L * pid + k, isWaste));
				}
			}

			// create the matrices and links; all products of a process share
			// the same links, but can have different amounts
			int n = techIndex.size();
			var a = new double[n][n];
			var b = new double[n];
			var system = new ProductSystem();
			system.referenceProcess = new Process();
			system.referenceProcess.id = 1;

			for (int i = 0; i < n; i++) {
				double sign = techIndex.at(i).isWaste() ? -1 : 1;
				a[i][i] = sign * (0.5 + random.nextDouble());
				b[i] = random.nextDouble();
			}
			for (long pid = 1; pid <= processCount; pid++) {
				var providers = new ArrayList<Integer>();
				for (int i = 0; i < n; i++) {
					if (techIndex.at(i).providerId() != pid
						&& random.nextDouble() < 0.3) {
						providers.add(i);
					}
				}
				for (int i : providers) {
					var provider = techIndex.at(i);
					var link = new ProcessLink();
					link.processId = pid;
					link.providerId = provider.providerId();
					link.flowId = provider.flowId();
					system.processLinks.add(link);
					// add some double links; they are summed up in the matrix
					if (random.nextInt(5) == 0) {
						system.processLinks.add(link.copy());
					}

					// a unit of j requires less than 0.8 units in total from its
					// providers, so that the path expansion always converges
					for (var consumer : techIndex.getProviders(pid)) {
						int j = techIndex.of(consumer);
						double share = 0.8 * random.nextDouble() / providers.size();
						a[i][j] = -share
							* Math.signum(a[i][i]) * Math.abs(a[j][j]);
					}
				}
			}

			// assign the groups
			var groups = new HashMap<Long, String>();
			for (var name : List.of("A", "B", "C")) {
				var group = new AnalysisGroup();
				group.name = name;
				system.analysisGroups.add(group);
			}
			for (long pid = 1; pid <= processCount; pid++) {
				if (random.nextDouble() < 0.5)
					continue;
				var group = system.analysisGroups.get(random.nextInt(3));
				group.processes.add(pid);
				groups.put(pid, group.name);
			}
			if (groups.isEmpty()) {
				system.analysisGroups.getFirst().processes.add(2L);
				groups.put(2L, "A");
			}
			groups.putIfAbsent(1L, "Top");

			double demand = Math.signum(a[0][0]) * (0.5 + 2 * random.nextDouble());
			return new RandomSystem(techIndex, a, b, demand, system, groups);
		}

		private static TechFlow techFlowOf(long pid, long flowId, boolean waste) {
			var process = new ProcessDescriptor();
			process.id = pid;
			var flow = new FlowDescriptor();
			flow.id = flowId;
			flow.flowType = waste ? FlowType.WASTE_FLOW : FlowType.PRODUCT_FLOW;
			return TechFlow.of(process, flow);
		}

		/// Follows the supply paths step by step. In each step, the demands of
		/// the previous step are fulfilled by the providers. Demands at a
		/// grouped provider go to its group, other providers inherit the group
		/// of their consumer.
		Map<String, Double> expandPaths() {
			int n = a.length;
			var results = new HashMap<String, Double>();
			var demands = new HashMap<String, double[]>();
			var initial = new double[n];
			initial[0] = demand;
			demands.put(groups.get(1L), initial);

			for (int step = 0; step < 250; step++) {
				var next = new HashMap<String, double[]>();
				demands.forEach((group, amounts) -> {
					for (int j = 0; j < n; j++) {
						if (amounts[j] == 0)
							continue;
						double scaling = amounts[j] / a[j][j];
						results.merge(group, scaling * b[j], Double::sum);
						for (int i = 0; i < n; i++) {
							if (i == j || a[i][j] == 0)
								continue;
							var nextGroup = groups.getOrDefault(
								techIndex.at(i).providerId(), group);
							next.computeIfAbsent(nextGroup, _ -> new double[n])[i]
								-= scaling * a[i][j];
						}
					}
				});
				demands.clear();
				demands.putAll(next);
			}
			return results;
		}

		void check(String label, Map<String, Double> expected) {
			var elem = new FlowDescriptor();
			elem.id = 1;
			elem.flowType = FlowType.ELEMENTARY_FLOW;
			var flow = EnviFlow.outputOf(elem);

			var data = new MatrixData();
			data.techIndex = techIndex;
			data.demand = Demand.of(techIndex.at(0), demand);
			data.techMatrix = DenseMatrix.of(a);
			data.enviIndex = EnviIndex.create();
			data.enviIndex.add(flow);
			data.enviMatrix = DenseMatrix.of(new double[][]{b});
			var context = SolverContext.of(data);

			for (var provider : List.of(
				ResultProviders.solveEager(context),
				ResultProviders.solveLazy(context))) {
				var result = new LcaResult(provider);
				var groupResult = AnalysisGroupResult.of(system, result);
				assertFalse(label, groupResult.isEmpty());
				var values = groupResult.getResultsOf(flow);
				assertEquals(label, expected.keySet(), values.keySet());
				double sum = 0;
				for (var e : expected.entrySet()) {
					double value = values.get(e.getKey());
					sum += value;
					assertEquals(
						label + " / " + e.getKey(), e.getValue(), value, 1e-10);
				}
				assertEquals(label, result.getTotalFlowValueOf(flow), sum, 1e-10);
				result.dispose();
			}
		}
	}
}
