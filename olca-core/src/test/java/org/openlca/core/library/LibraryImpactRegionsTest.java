package org.openlca.core.library;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.openlca.core.Tests;
import org.openlca.core.database.IDatabase;
import org.openlca.core.library.export.LibraryExport;
import org.openlca.core.math.SystemCalculator;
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
import org.openlca.util.Dirs;

/// Characterization factors from libraries must fall back to the default
/// factor (the factor without location) for flows with a location for which
/// there is no regionalized factor, and regionalized factors from libraries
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

	/// Mounts a library with an LCIA method that has a factor of 2 for the
	/// flow `e`. In the regionalized version, it has an additional factor of
	/// 5 for `e` in `FR`.
	private void mountLibrary(boolean regionalized) {
		var units = UnitGroup.of("Units of mass", "kg");
		var mass = FlowProperty.of("Mass", units);
		var e = Flow.elementary("e", mass);
		var I = ImpactCategory.of("I");
		I.factor(e, 2.0);
		if (regionalized) {
			var fr = Location.of("FR");
			db.insert(fr);
			I.factor(e, 5.0).location = fr;
		}
		var M = ImpactMethod.of("M");
		M.impactCategories.add(I);
		db.insert(units, mass, e, I, M);

		var info = LibraryInfo.of("lib").isRegionalized(regionalized);
		new LibraryExport(db, new File(libRoot.folder(), "lib"))
			.withConfig(info)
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
