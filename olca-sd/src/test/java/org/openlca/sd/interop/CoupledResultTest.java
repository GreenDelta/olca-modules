package org.openlca.sd.interop;

import static org.junit.Assert.*;

import java.util.List;
import java.util.Map;

import org.junit.Test;
import org.openlca.core.matrix.Demand;
import org.openlca.core.matrix.MatrixData;
import org.openlca.core.matrix.format.DenseMatrix;
import org.openlca.core.matrix.index.EnviFlow;
import org.openlca.core.matrix.index.EnviIndex;
import org.openlca.core.matrix.index.ImpactIndex;
import org.openlca.core.matrix.index.TechFlow;
import org.openlca.core.matrix.index.TechIndex;
import org.openlca.core.matrix.solvers.JavaSolver;
import org.openlca.core.model.FlowType;
import org.openlca.core.model.descriptors.FlowDescriptor;
import org.openlca.core.model.descriptors.ImpactDescriptor;
import org.openlca.core.model.descriptors.ProcessDescriptor;
import org.openlca.core.results.LcaResult;
import org.openlca.core.results.providers.FactorizationSolver;
import org.openlca.core.results.providers.ResultProvider;
import org.openlca.core.results.providers.SolverContext;
import org.openlca.sd.eqn.SimulationState;
import org.openlca.sd.model.SimSpecs;

public class CoupledResultTest {

	private static final double[] NO_COSTS = null;

	private final ImpactDescriptor impact = impactOf(42);
	private final CoupledResult result = new CoupledResult(new SimSpecs());

	@Test
	public void testCostsWithoutImpacts() {
		append(1, resultOf(2, false, 3), resultOf(1, false, 5));
		append(2, resultOf(4, false, 3), resultOf(1, false, -20));
		assertTrue(result.hasCosts());
		assertFalse(result.hasImpactResults());
		assertArrayEquals(
			new double[]{11, -8}, result.costResults(), 1e-10);
	}

	@Test
	public void testCostsAndImpacts() {
		append(1, resultOf(2, true, 3), resultOf(1, true, 5));
		append(2, resultOf(4, true, 3), resultOf(1, true, 5));
		assertTrue(result.hasCosts());
		assertTrue(result.hasImpactResults());
		assertArrayEquals(
			new double[]{11, 17}, result.costResults(), 1e-10);
		assertArrayEquals(
			new double[]{30, 50}, result.impactResultsOf(impact), 1e-10);
	}

	@Test
	public void testImpactsWithoutCosts() {
		append(1, resultOf(2, true, NO_COSTS));
		assertFalse(result.hasCosts());
		assertArrayEquals(new double[]{0}, result.costResults(), 1e-10);
		assertArrayEquals(
			new double[]{20}, result.impactResultsOf(impact), 1e-10);
	}

	@Test
	public void testNoSystems() {
		append(1);
		assertEquals(1, result.size());
		assertFalse(result.hasCosts());
		assertFalse(result.hasImpactResults());
	}

	@Test
	public void testDisposeAlways() {
		for (var withImpacts : new boolean[]{true, false}) {
			var disposed = new boolean[1];
			var lcaResult = new LcaResult(
				providerOf(1, withImpacts, NO_COSTS)) {
				@Override
				public void dispose() {
					super.dispose();
					disposed[0] = true;
				}
			};
			append(1, lcaResult);
			assertTrue(disposed[0]);
		}
	}

	private void append(int iteration, LcaResult... results) {
		var state = new SimulationState(iteration, iteration, Map.of());
		result.appendDispose(state, List.of(results));
	}

	private LcaResult resultOf(
		double demand, boolean withImpacts, double... costs) {
		return new LcaResult(providerOf(demand, withImpacts, costs));
	}

	/// A system with a single process with an impact result of 10 per unit of
	/// product.
	private ResultProvider providerOf(
		double demand, boolean withImpacts, double... costs) {
		var process = new ProcessDescriptor();
		process.id = 1;
		var product = flowOf(2, FlowType.PRODUCT_FLOW);
		var techFlow = TechFlow.of(process, product);

		var data = new MatrixData();
		data.demand = Demand.of(techFlow, demand);
		data.techIndex = new TechIndex(techFlow);
		data.techMatrix = DenseMatrix.of(new double[][]{{1}});
		data.costVector = costs;
		if (withImpacts) {
			data.enviIndex = EnviIndex.create();
			data.enviIndex.add(
				EnviFlow.outputOf(flowOf(3, FlowType.ELEMENTARY_FLOW)));
			data.enviMatrix = DenseMatrix.of(new double[][]{{5}});
			data.impactIndex = ImpactIndex.of(List.of(impact));
			data.impactMatrix = DenseMatrix.of(new double[][]{{2}});
		}
		return FactorizationSolver.solve(
			SolverContext.of(data).withSolver(new JavaSolver()));
	}

	private static FlowDescriptor flowOf(long id, FlowType type) {
		var flow = new FlowDescriptor();
		flow.id = id;
		flow.flowType = type;
		return flow;
	}

	private static ImpactDescriptor impactOf(long id) {
		var impact = new ImpactDescriptor();
		impact.id = id;
		return impact;
	}
}
