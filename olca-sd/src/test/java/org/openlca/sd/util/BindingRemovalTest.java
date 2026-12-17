package org.openlca.sd.util;

import static org.junit.Assert.*;

import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.openlca.core.model.ModelType;
import org.openlca.sd.model.Auxil;
import org.openlca.sd.model.EntityRef;
import org.openlca.sd.model.Id;
import org.openlca.sd.model.SdModel;
import org.openlca.sd.model.SystemBinding;
import org.openlca.sd.model.VarBinding;
import org.openlca.sd.model.cells.Cell;

public class BindingRemovalTest {

	private final VarBinding a = new VarBinding(Id.of("a"), "p", null);
	private final VarBinding b = new VarBinding(Id.of("b"), "q", null);
	private SdModel model;
	private SystemBinding system;

	@Before
	public void setup() {
		model = new SdModel();
		system = new SystemBinding(
			new EntityRef("system", "system", ModelType.PRODUCT_SYSTEM));
		system.varBindings().addAll(List.of(a, b));
		model.lca().systemBindings().add(system);
		model.lca().paramBindings().addAll(List.of(b, a));
	}

	@Test
	public void testRemoveAndUndo() {
		var removal = BindingRemoval.run(model, Id.of("A"));
		assertEquals(List.of(b), model.lca().paramBindings());
		assertEquals(List.of(b), system.varBindings());

		removal.undo();
		assertEquals(List.of(b, a), model.lca().paramBindings());
		assertEquals(List.of(b, a), system.varBindings());
	}

	@Test
	public void testRename() {
		var variable = new Auxil(Id.of("a"), Cell.of(1));
		model.vars().add(variable);
		VarRenamer.rename(model, variable, Id.of("c")).orElseThrow();
		var c = new VarBinding(Id.of("c"), "p", null);
		assertEquals(List.of(b, c), model.lca().paramBindings());
		assertEquals(List.of(c, b), system.varBindings());
	}
}
