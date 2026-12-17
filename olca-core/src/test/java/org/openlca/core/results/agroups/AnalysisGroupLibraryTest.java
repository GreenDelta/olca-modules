package org.openlca.core.results.agroups;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.openlca.core.Tests;
import org.openlca.core.database.IDatabase;
import org.openlca.core.library.LibMatrix;
import org.openlca.core.library.Library;
import org.openlca.core.library.LibraryDir;
import org.openlca.core.library.reader.LibReaderRegistry;
import org.openlca.core.math.SystemCalculator;
import org.openlca.core.matrix.format.DenseMatrix;
import org.openlca.core.matrix.index.EnviFlow;
import org.openlca.core.matrix.index.EnviIndex;
import org.openlca.core.matrix.index.TechFlow;
import org.openlca.core.matrix.index.TechIndex;
import org.openlca.core.matrix.io.index.IxContext;
import org.openlca.core.matrix.io.index.IxEnviIndex;
import org.openlca.core.matrix.io.index.IxTechIndex;
import org.openlca.core.matrix.solvers.JavaSolver;
import org.openlca.core.model.AnalysisGroup;
import org.openlca.core.model.CalculationSetup;
import org.openlca.core.model.Flow;
import org.openlca.core.model.FlowProperty;
import org.openlca.core.model.Process;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.model.UnitGroup;
import org.openlca.core.results.providers.LazyLibrarySolver;
import org.openlca.util.Dirs;

/// ```
/// Root -+- #A1 -- L1 -- L2 -- L3
///       +- #B1 (= L3)
///```
/// Tests a system that is linked to a library with the processes L1, L2, and
/// L3. The links between the library processes are not visible in the product
/// system. Thus, everything that is delivered within the library belongs to the
/// group of the process that is linked to the library: A1 also contains the
/// share of L3 that is used in L2.
public class AnalysisGroupLibraryTest {

	private final IDatabase db = Tests.getDb();
	private LibraryDir libDir;
	private Library lib;
	private ProductSystem system;

	@Before
	public void setup() throws Exception {
		db.clear();
		libDir = LibraryDir.of(Files.createTempDirectory("_olca_tests").toFile());
		lib = libDir.create("testlib 1");

		var units = UnitGroup.of("Units of mass", "kg");
		var mass = FlowProperty.of("Mass", units);
		var e = Flow.elementary("e", mass);
		db.insert(units, mass, e);

		// create the library
		var libProcesses = List.of(
			libProcessOf("L1", mass),
			libProcessOf("L2", mass),
			libProcessOf("L3", mass));
		var techIdx = new TechIndex();
		for (var p : libProcesses) {
			techIdx.add(TechFlow.of(p));
		}
		var enviIdx = EnviIndex.create();
		enviIdx.add(EnviFlow.outputOf(e));
		var ctx = IxContext.of(db);
		IxTechIndex.of(techIdx, ctx).writeToDir(lib.folder());
		IxEnviIndex.of(enviIdx, ctx).writeToDir(lib.folder());
		LibMatrix.A.write(lib, libMatrixA());
		LibMatrix.B.write(lib, DenseMatrix.of(new double[][]{{1, 1, 1}}));

		// create the foreground system
		var l1 = libProcesses.get(0);
		var l3 = libProcesses.get(2);
		var a1 = Process.of("#A1", db.insert(Flow.product("a1", mass)));
		a1.output(e, 1);
		a1.input(l1.quantitativeReference.flow, 1);
		a1 = db.insert(a1);
		var root = Process.of("Root", db.insert(Flow.product("root", mass)));
		root.output(e, 1);
		root.input(a1.quantitativeReference.flow, 1);
		root.input(l3.quantitativeReference.flow, 1);
		root = db.insert(root);

		system = ProductSystem.of(root)
			.link(a1, root)
			.link(l3, root)
			.link(l1, a1);
		system.analysisGroups.add(groupOf("A1", a1));
		system.analysisGroups.add(groupOf("B1", l3));
		system = db.insert(system);
	}

	@After
	public void cleanup() {
		db.clear();
		Dirs.delete(libDir.folder());
	}

	@Test
	public void testPreCalculatedLibrary() {
		var inverse = new JavaSolver().invert(libMatrixA());
		LibMatrix.INV.write(lib, inverse);
		check(true);
	}

	@Test
	public void testSparseLibrary() {
		check(false);
	}

	private void check(boolean isLazy) {
		var result = new SystemCalculator(db)
			.withLibraries(LibReaderRegistry.of(db, lib))
			.calculate(CalculationSetup.of(system));
		try {
			assertEquals(isLazy, result.provider() instanceof LazyLibrarySolver);
			assertEquals(1, result.enviIndex().size());
			var flow = result.enviIndex().at(0);
			var values = AnalysisGroupResult.of(system, result).getResultsOf(flow);
			var expected = Map.of("Top", 1.0, "A1", 4.0, "B1", 1.0);
			assertEquals(expected.keySet(), values.keySet());
			double sum = 0;
			for (var e : expected.entrySet()) {
				assertEquals(e.getValue(), values.get(e.getKey()), 1e-10);
				sum += values.get(e.getKey());
			}
			assertEquals(result.getTotalFlowValueOf(flow), sum, 1e-10);
			assertTrue(sum > 0);
		} finally {
			result.dispose();
		}
	}

	private DenseMatrix libMatrixA() {
		return DenseMatrix.of(new double[][]{
			{1, 0, 0},
			{-1, 1, 0},
			{0, -1, 1}
		});
	}

	private Process libProcessOf(String name, FlowProperty quantity) {
		var process = Process.of(name, db.insert(Flow.product(name, quantity)));
		process.library = lib.name();
		return db.insert(process);
	}

	private AnalysisGroup groupOf(String name, Process process) {
		var group = new AnalysisGroup();
		group.name = name;
		group.processes.add(process.id);
		return group;
	}
}
