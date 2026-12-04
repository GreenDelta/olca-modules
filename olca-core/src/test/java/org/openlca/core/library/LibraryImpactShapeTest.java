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
import org.openlca.util.Dirs;

/// When none of the characterization factors match a flow of the full
/// intervention index (foreground + library flows), the impact matrix must
/// still have the shape of that full index. Here, the processes and the LCIA
/// method come from two different libraries without common flows.
public class LibraryImpactShapeTest {

	private final IDatabase db = Tests.getDb();
	private LibraryDir libRoot;

	@Before
	public void setup() throws IOException {
		db.clear();
		var dir = Files.createTempDirectory("_olca_tests").toFile();
		libRoot = LibraryDir.of(dir);

		// process library: P -> e
		var units = UnitGroup.of("Units of mass", "kg");
		var mass = FlowProperty.of("Mass", units);
		var p = Flow.product("p", mass);
		var e = Flow.elementary("e", mass);
		var P = Process.of("P", p);
		P.output(e, 1.0);
		db.insert(units, mass, p, e, P);
		new LibraryExport(db, new File(dir, "processes")).run();
		db.clear();

		// method library: I with a factor for ej
		units = UnitGroup.of("Units of mass", "kg");
		mass = FlowProperty.of("Mass", units);
		var ej = Flow.elementary("ej", mass);
		var I = ImpactCategory.of("I");
		I.factor(ej, 2.0);
		var M = ImpactMethod.of("M");
		M.impactCategories.add(I);
		db.insert(units, mass, ej, I, M);
		new LibraryExport(db, new File(dir, "methods")).run();
		db.clear();

		Mounter.of(db, libRoot.getLibrary("processes").orElseThrow()).run();
		Mounter.of(db, libRoot.getLibrary("methods").orElseThrow()).run();
	}

	@After
	public void cleanup() {
		db.clear();
		Dirs.delete(libRoot.folder());
	}

	@Test
	public void testNoMatchingFactors() {
		var mass = db.getForName(FlowProperty.class, "Mass");
		var P = db.getForName(Process.class, "P");
		var M = db.getForName(ImpactMethod.class, "M");
		var I = db.getForName(ImpactCategory.class, "I");
		assertNotNull(P);
		assertNotNull(M);
		assertNotNull(I);

		// the foreground process has its own elementary flow e2
		// and is linked to the library process P
		var e2 = db.insert(Flow.elementary("e2", mass));
		var q = Flow.product("q", mass);
		var Q = Process.of("Q", q);
		Q.output(e2, 1.0);
		Q.input(P.quantitativeReference.flow, 1.0);
		db.insert(q, Q);
		var system = db.insert(ProductSystem.of(Q).link(P, Q));

		var setup = CalculationSetup.of(system).withImpactMethod(M);
		var r = new SystemCalculator(db)
			.withLibraries(libRoot)
			.calculate(setup);

		assertEquals(2, r.enviIndex().size());
		assertEquals(0.0, r.getTotalImpactValueOf(Descriptor.of(I)), 1e-16);
	}
}
