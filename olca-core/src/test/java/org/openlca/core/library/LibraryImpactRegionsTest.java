package org.openlca.core.library;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import java.util.function.Function;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.openlca.core.Tests;
import org.openlca.core.database.IDatabase;
import org.openlca.core.library.export.LibraryExport;
import org.openlca.core.library.reader.LibReaderRegistry;
import org.openlca.core.math.SystemCalculator;
import org.openlca.core.matrix.MatrixData;
import org.openlca.core.matrix.index.TechIndex;
import org.openlca.core.model.CalculationSetup;
import org.openlca.core.model.Flow;
import org.openlca.core.model.FlowProperty;
import org.openlca.core.model.ImpactCategory;
import org.openlca.core.model.ImpactMethod;
import org.openlca.core.model.Location;
import org.openlca.core.model.Process;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.model.UnitGroup;
import org.openlca.core.model.descriptors.Descriptor;
import org.openlca.core.results.LcaResult;
import org.openlca.core.results.providers.InMemLibrarySolver;
import org.openlca.core.results.providers.LazyLibrarySolver;
import org.openlca.core.results.providers.ResultProvider;
import org.openlca.core.results.providers.SolverContext;
import org.openlca.core.results.providers.libblocks.LibraryInversionSolver;
import org.openlca.util.Dirs;

/// Characterization factors from libraries must fall back to the default
/// factor (the factor without location) for flows with a location for which
/// there is no regionalized factor (or where it is zero, which is the same in a
/// library matrix), and regionalized factors from libraries
/// must not be used in non-regionalized calculations.
public class LibraryImpactRegionsTest {

	private final IDatabase db = Tests.getDb();
	private LibraryDir libRoot;

	@Before
	public void setup() throws IOException {
		db.clear();
		libRoot = LibraryDir.of(Files.createTempDirectory("_olca_tests").toFile());
	}

	@After
	public void cleanup() {
		db.clear();
		Dirs.delete(libRoot.folder());
	}

	@Test
	public void testNonRegionalizedLibrary() {
		mountLibrary(false);
		var de = db.insert(Location.of("DE"));
		var system = systemOf("Q", de);
		assertEquals(6.0, calculate(system, true), 1e-10);
		assertEquals(6.0, calculate(system, false), 1e-10);
	}

	@Test
	public void testRegionalizedLibrary() {
		mountLibrary(true);
		var de = db.insert(Location.of("DE"));
		var fr = db.getForName(Location.class, "FR");
		assertNotNull(fr);

		// no regionalized factor for DE -> default factor
		var systemDE = systemOf("Q_DE", de);
		assertEquals(6.0, calculate(systemDE, true), 1e-10);
		assertEquals(6.0, calculate(systemDE, false), 1e-10);

		// regionalized factor for FR, but only in regionalized calculations
		var systemFR = systemOf("Q_FR", fr);
		assertEquals(15.0, calculate(systemFR, true), 1e-10);
		assertEquals(6.0, calculate(systemFR, false), 1e-10);

		// no location -> default factor
		var system = systemOf("Q", null);
		assertEquals(6.0, calculate(system, true), 1e-10);
		assertEquals(6.0, calculate(system, false), 1e-10);
	}

	@Test
	public void testRegionalFactorOfZero() {
		// 0 cannot be distinguished from a missing factor in a library matrix;
		// thus, the default factor is used
		mountLibrary(true, 0.0, false);
		var fr = db.getForName(Location.class, "FR");
		var system = systemOf("Q_FR", fr);
		assertEquals(6.0, calculate(system, true), 1e-10);
		assertEquals(6.0, calculate(system, false), 1e-10);
	}

	@Test
	public void testLinkedLibraryProcess() {
		// the library process P (no location) emits 1 unit of e
		mountLibrary(true, 5.0, true);
		var systemDE = linkedSystemOf("Q_DE", db.insert(Location.of("DE")));
		var systemFR = linkedSystemOf(
			"Q_FR", db.getForName(Location.class, "FR"));
		var I = db.getForName(ImpactCategory.class, "I");
		checkSolvers(systemDE, true, I, 3 * 2 + 2);
		checkSolvers(systemDE, false, I, 3 * 2 + 2);
		checkSolvers(systemFR, true, I, 3 * 5 + 2);
		checkSolvers(systemFR, false, I, 3 * 2 + 2);
	}

	@Test
	public void testLinkedLibraryProcessWithFactorOfZero() {
		mountLibrary(true, 0.0, true);
		var system = linkedSystemOf(
			"Q_FR", db.getForName(Location.class, "FR"));
		var I = db.getForName(ImpactCategory.class, "I");
		checkSolvers(system, true, I, 3 * 2 + 2);
		checkSolvers(system, false, I, 3 * 2 + 2);
	}

	@Test
	public void testMixedMethod() {
		// add impact categories that are not in the library to the method, so
		// that there are library and database categories in the same method
		mountLibrary(true, 5.0, true);
		var e = db.getForName(Flow.class, "e");
		var fr = db.getForName(Location.class, "FR");
		var J = ImpactCategory.of("J");
		J.factor(e, 10.0);
		var K = ImpactCategory.of("K");
		K.factor(e, 100.0);
		K.factor(e, 200.0).location = fr;
		db.insert(J, K);
		var M = db.getForName(ImpactMethod.class, "M");
		M.impactCategories.add(J);
		M.impactCategories.add(K);
		db.update(M);

		var system = linkedSystemOf("Q_FR", fr);
		var I = db.getForName(ImpactCategory.class, "I");
		checkSolvers(system, true, I, 3 * 5 + 2);
		checkSolvers(system, true, J, 3 * 10 + 10);
		checkSolvers(system, true, K, 3 * 200 + 100);
		checkSolvers(system, false, I, 3 * 2 + 2);
		checkSolvers(system, false, J, 3 * 10 + 10);
		checkSolvers(system, false, K, 3 * 100 + 100);
	}

	private void mountLibrary(boolean regionalized) {
		mountLibrary(regionalized, 5.0, false);
	}

	/// Mounts a library with an LCIA method that has a factor of 2 for the
	/// flow `e`. In the regionalized version, it has an additional factor for
	/// `e` in `FR`. Optionally, the library also contains a process `P` that
	/// emits 1 unit of `e`, and the pre-calculated inverse.
	private void mountLibrary(
		boolean regionalized, double factorFR, boolean withProcess
	) {
		var units = UnitGroup.of("Units of mass", "kg");
		var mass = FlowProperty.of("Mass", units);
		var e = Flow.elementary("e", mass);
		var I = ImpactCategory.of("I");
		I.factor(e, 2.0);
		if (regionalized) {
			var fr = Location.of("FR");
			db.insert(fr);
			I.factor(e, factorFR).location = fr;
		}
		var M = ImpactMethod.of("M");
		M.impactCategories.add(I);
		db.insert(units, mass, e, I, M);
		if (withProcess) {
			var p = db.insert(Flow.product("p", mass));
			var P = Process.of("P", p);
			P.output(e, 1.0);
			db.insert(P);
		}

		var info = LibraryInfo.of("lib").isRegionalized(regionalized);
		new LibraryExport(db, new File(libRoot.folder(), "lib"))
			.withConfig(info)
			.withInversion(withProcess)
			.run();
		var lib = libRoot.getLibrary("lib").orElseThrow();
		db.clear();
		Mounter.of(db, lib).run();
	}

	/// Creates a product system with a foreground process with the given
	/// location that emits 3 units of the library flow `e`.
	private ProductSystem systemOf(String name, Location location) {
		var mass = db.getForName(FlowProperty.class, "Mass");
		var e = db.getForName(Flow.class, "e");
		var q = Flow.product(name, mass);
		var Q = Process.of(name, q);
		Q.location = location;
		Q.output(e, 3.0);
		db.insert(q, Q);
		return db.insert(ProductSystem.of(Q));
	}

	/// Same as `systemOf` but with an additional input from the library
	/// process `P`.
	private ProductSystem linkedSystemOf(String name, Location location) {
		var P = db.getForName(Process.class, "P");
		var system = systemOf(name, location);
		var Q = system.referenceProcess;
		Q.input(P.quantitativeReference.flow, 1.0);
		Q = db.update(Q);
		return db.insert(ProductSystem.of(Q).link(P, Q));
	}

	/// Checks the result of the given impact category for all solvers that can
	/// handle library links.
	private void checkSolvers(
		ProductSystem system,
		boolean regionalized,
		ImpactCategory impact,
		double expected
	) {
		var setup = CalculationSetup.of(system)
			.withImpactMethod(db.getForName(ImpactMethod.class, "M"))
			.withRegionalization(regionalized);
		var data = MatrixData.of(db, TechIndex.of(db, setup))
			.withSetup(setup)
			.build();
		var context = SolverContext.of(db, data)
			.withLibraries(LibReaderRegistry.of(db, libRoot))
			.withSolver(Tests.getDefaultSolver());
		var solvers = Map.<String, Function<SolverContext, ResultProvider>>of(
			"LazyLibrarySolver", LazyLibrarySolver::solve,
			"InMemLibrarySolver", InMemLibrarySolver::solve,
			"LibraryInversionSolver", LibraryInversionSolver::solve);
		solvers.forEach((name, solver) -> {
			var r = new LcaResult(solver.apply(context));
			assertEquals(
				name + "; " + impact.name + "; regionalized=" + regionalized,
				expected, r.getTotalImpactValueOf(Descriptor.of(impact)), 1e-10);
		});
	}

	private double calculate(ProductSystem system, boolean regionalized) {
		var M = db.getForName(ImpactMethod.class, "M");
		var I = db.getForName(ImpactCategory.class, "I");
		var setup = CalculationSetup.of(system)
			.withImpactMethod(M)
			.withRegionalization(regionalized);
		var r = new SystemCalculator(db)
			.withLibraries(libRoot)
			.calculate(setup);
		return r.getTotalImpactValueOf(Descriptor.of(I));
	}
}
