package org.openlca.sd.util;

import static org.junit.Assert.*;

import org.junit.Test;
import org.openlca.sd.model.Auxil;
import org.openlca.sd.model.Id;
import org.openlca.sd.model.Rate;
import org.openlca.sd.model.SdModel;
import org.openlca.sd.model.Stock;
import org.openlca.sd.model.cells.Cell;
import org.openlca.sd.model.cells.EqnCell;

import java.util.List;

public class VarRenamerTest {

	@Test
	public void testRename() {
		var flow = new Rate(Id.of("a flow"), Cell.of(42), "");
		var aux = new Auxil(Id.of("Aux"), Cell.of("2 * \"a Flow\""), "");
		var stock = new Stock(
			Id.of("Stock"),
			Cell.of("\"Aux\"  +  A_Flow  + 7"),
			"",
			List.of(Id.of("A FLOW")),
			List.of());

		var model = new SdModel();
		model.vars().addAll(List.of(flow, aux, stock));

		VarRenamer.rename(model, flow, Id.of("Ein Fluss")).orElseThrow();

		assertEquals("2 * ein_fluss", ((EqnCell) aux.def()).value());
		assertEquals("\"Aux\"  +  ein_fluss  + 7", ((EqnCell) stock.def()).value());
		assertEquals(Id.of("ein Fluss"), stock.inFlows().getFirst());
		assertEquals(1, stock.inFlows().size());
		assertTrue(stock.outFlows().isEmpty());
	}

	@Test
	public void testQuoteNames() {
		var rate = new Auxil(Id.of("rate"), Cell.of(21), "");
		var aux = new Auxil(Id.of("aux"), Cell.of("2 * Rate + MAX(rate, 1)"), "");
		var model = new SdModel();
		model.vars().addAll(List.of(rate, aux));

		// a plain name would be read as a subtraction
		VarRenamer.rename(model, rate, Id.of("CO2-Rate")).orElseThrow();
		assertEquals(
			"2 * \"CO2-Rate\" + MAX(\"CO2-Rate\", 1)",
			((EqnCell) aux.def()).value());

		// quotes are removed again, when they are not required
		VarRenamer.rename(model, rate, Id.of("CO2 Rate")).orElseThrow();
		assertEquals(
			"2 * co2_rate + MAX(co2_rate, 1)",
			((EqnCell) aux.def()).value());
	}
}
