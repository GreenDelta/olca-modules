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
import org.openlca.core.model.Process;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.model.UnitGroup;
import org.openlca.core.model.descriptors.Descriptor;
import org.openlca.core.results.LcaResult;
import org.openlca.util.Dirs;

/// A foreground process that only has elementary flows from a library (but no
/// link to a library process) must be characterized with the factors of an
/// LCIA method from that library.
public class LibraryImpactsTest {

	private final IDatabase db = Tests.getDb();
	private LibraryDir libRoot;

	@Before
	public void setup() throws IOException {
		// mount a fresh library to the database
		db.clear();
		var units = UnitGroup.of("Units of mass", "kg");
		var mass = FlowProperty.of("Mass", units);
		var p = Flow.product("p", mass);
		var e = Flow.elementary("e", mass);
		var P = Process.of("P", p);
		P.output(e, 1.0);
		var I = ImpactCategory.of("I");
		I.factor(e, 2.0);
		var M = ImpactMethod.of("M");
		M.impactCategories.add(I);
		db.insert(units, mass, p, e, P, I, M);

		var dir = Files.createTempDirectory("_olca_tests").toFile();
		libRoot = LibraryDir.of(dir);
		new LibraryExport(db, new File(dir, "lib")).run();
		var lib = libRoot.getLibrary("lib").orElseThrow();
		db.clear();
		Mounter.of(db, lib).run();
	}

	@After
	public void cleanup() {
		db.clear();
		Dirs.delete(libRoot.folder());
	}

	@Test
	public void testWithLibraryFlowOnly() {
		var mass = db.getForName(FlowProperty.class, "Mass");
		var e = db.getForName(Flow.class, "e");
		assertNotNull(e);

		// a foreground process Q just with the elementary flow
		// from the library
		var q = Flow.product("q", mass);
		var Q = Process.of("Q", q);
		Q.output(e, 3.0);
		db.insert(q, Q);
		var system = db.insert(ProductSystem.of(Q));

		var r = calculate(system);
		assertEquals(3.0, flowResultOf(r), 1e-10);
		assertEquals(6.0, impactResultOf(r), 1e-10);
	}

	@Test
	public void testWithLibraryProcess() {
		var mass = db.getForName(FlowProperty.class, "Mass");
		var e = db.getForName(Flow.class, "e");
		var P = db.getForName(Process.class, "P");
		assertNotNull(P);

		var q = Flow.product("q", mass);
		var Q = Process.of("Q", q);
		Q.output(e, 3.0);
		Q.input(P.quantitativeReference.flow, 1.0);
		db.insert(q, Q);
		var system = db.insert(ProductSystem.of(Q).link(P, Q));

		var r = calculate(system);
		assertEquals(4.0, flowResultOf(r), 1e-10);
		assertEquals(8.0, impactResultOf(r), 1e-10);
	}

	private LcaResult calculate(ProductSystem system) {
		var method = db.getForName(ImpactMethod.class, "M");
		assertNotNull(method);
		var setup = CalculationSetup.of(system).withImpactMethod(method);
		return new SystemCalculator(db)
				.withLibraries(libRoot)
				.calculate(setup);
	}

	private double flowResultOf(LcaResult r) {
		var ei = r.enviIndex().stream()
				.filter(i -> i.flow().name.equals("e"))
				.findAny()
				.orElseThrow();
		return r.getTotalFlowValueOf(ei);
	}

	private double impactResultOf(LcaResult r) {
		var I = db.getForName(ImpactCategory.class, "I");
		return r.getTotalImpactValueOf(Descriptor.of(I));
	}
}
