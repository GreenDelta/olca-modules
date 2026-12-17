package org.openlca.sd.model;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openlca.core.model.AllocationMethod;
import org.openlca.core.model.ModelType;

public class RoundTripTest {

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	@Test
	public void testExampleRoundTrip() throws IOException {
		var stream = getClass().getResourceAsStream("/org/openlca/sd/xmile/example.xml");
		assertNotNull(stream);

		SdModel model = SdModel.readFrom(stream).orElseThrow();

		File file = folder.newFile("output.xml");
		model.writeTo(file).orElseThrow();

		// Read it back
		SdModel model2 = SdModel.readFrom(Files.newInputStream(file.toPath())).orElseThrow();

		// Basic checks
		assertEquals(model.simSpecs().start(), model2.simSpecs().start(), 1e-6);
		assertEquals(model.simSpecs().end(), model2.simSpecs().end(), 1e-6);
		assertEquals(model.simSpecs().dt(), model2.simSpecs().dt(), 1e-6);
		assertEquals(model.vars().stream().filter(v -> v instanceof Auxil).count(),
				model2.vars().stream().filter(v -> v instanceof Auxil).count());
		assertEquals(model.vars().stream().filter(v -> v instanceof Rate).count(),
				model2.vars().stream().filter(v -> v instanceof Rate).count());
		assertEquals(model.vars().stream().filter(v -> v instanceof Stock).count(),
				model2.vars().stream().filter(v -> v instanceof Stock).count());
	}

	@Test
	public void testArraysRoundTrip() throws IOException {
		var stream = getClass().getResourceAsStream("/org/openlca/sd/xmile/arrays.xml");
		assertNotNull(stream);

		SdModel model = SdModel.readFrom(stream).orElseThrow();

		File file = folder.newFile("arrays_output.xml");
		model.writeTo(file).orElseThrow();

		// Read it back
		SdModel model2 = SdModel.readFrom(Files.newInputStream(file.toPath())).orElseThrow();

		assertEquals(model.dimensions().size(), model2.dimensions().size());
		assertEquals(model.vars().size(), model2.vars().size());
	}

	@Test
	public void testAllocationMethods() throws IOException {
		var system = new EntityRef(
			"System", "a-product-system", ModelType.PRODUCT_SYSTEM);
		var model = new SdModel();
		model.setId("a-model");
		model.setName("Model");
		model.setSimSpecs(new SimSpecs());
		for (var method : AllocationMethod.values()) {
			var binding = new SystemBinding(system);
			binding.setAllocation(method);
			model.lca().systemBindings().add(binding);
		}
		// the methods defined in the processes are used by default
		model.lca().systemBindings().add(new SystemBinding(system));

		var file = folder.newFile("allocation_output.xml");
		model.writeTo(file).orElseThrow();
		var bindings = SdModel.readFrom(file)
			.orElseThrow()
			.lca()
			.systemBindings();

		var methods = AllocationMethod.values();
		assertEquals(methods.length + 1, bindings.size());
		for (int i = 0; i < methods.length; i++) {
			assertEquals(methods[i], bindings.get(i).allocation());
		}
		assertEquals(
			AllocationMethod.USE_DEFAULT, bindings.getLast().allocation());
	}

	@Test
	public void testRegionalization() throws IOException {
		var system = new EntityRef(
			"System", "a-product-system", ModelType.PRODUCT_SYSTEM);
		for (var regionalized : new boolean[]{true, false}) {
			// the flag should be also stored when there are no systems yet
			for (var withSystem : new boolean[]{true, false}) {
				var model = new SdModel();
				model.setId("a-model");
				model.setName("Model");
				model.setSimSpecs(new SimSpecs());
				model.lca().withRegionalization(regionalized);
				if (withSystem) {
					model.lca().systemBindings().add(new SystemBinding(system));
				}

				var file = folder.newFile();
				model.writeTo(file).orElseThrow();
				assertEquals(regionalized,
					Files.readString(file.toPath()).contains("regionalized="));
				var lca = SdModel.readFrom(file).orElseThrow().lca();
				assertEquals(regionalized, lca.withRegionalization());
				assertEquals(withSystem ? 1 : 0, lca.systemBindings().size());
			}
		}
	}

	@Test
	public void testParamBindings() throws IOException {
		var model = new SdModel();
		model.setId("a-model");
		model.setName("Model");
		model.setSimSpecs(new SimSpecs());
		var bindings = List.of(
			new VarBinding(Id.of("a"), "p", null),
			new VarBinding(Id.of("b"), "q", new EntityRef(
				"Impact", "an-impact", ModelType.IMPACT_CATEGORY)));
		model.lca().paramBindings().addAll(bindings);

		var file = folder.newFile();
		model.writeTo(file).orElseThrow();
		var lca = SdModel.readFrom(file).orElseThrow().lca();
		assertEquals(bindings, lca.paramBindings());
		assertTrue(lca.systemBindings().isEmpty());
	}

	@Test
	public void testCosts() throws IOException {
		for (var withCosts : new boolean[]{true, false}) {
			var model = new SdModel();
			model.setId("a-model");
			model.setName("Model");
			model.setSimSpecs(new SimSpecs());
			model.lca().withCosts(withCosts);

			var file = folder.newFile();
			model.writeTo(file).orElseThrow();
			assertEquals(withCosts,
				Files.readString(file.toPath()).contains("costs="));
			var lca = SdModel.readFrom(file).orElseThrow().lca();
			assertEquals(withCosts, lca.withCosts());
			assertFalse(lca.withRegionalization());
		}
	}
}
