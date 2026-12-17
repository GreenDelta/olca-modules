package org.openlca.sd.eqn;

import static org.junit.Assert.*;

import java.util.HashSet;
import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.openlca.sd.eqn.EqnProposal.Type;
import org.openlca.sd.model.Auxil;
import org.openlca.sd.model.Id;
import org.openlca.sd.model.Rate;
import org.openlca.sd.model.SdModel;
import org.openlca.sd.model.Stock;
import org.openlca.sd.model.cells.Cell;

/// In the equations of these tests, `|` is the position of the cursor.
public class EqnProposerTest {

	private SdModel model;

	@Before
	public void setup() {
		model = new SdModel();
		model.vars().add(new Stock(
			Id.of("Population"), Cell.of(100), "people", List.of(), List.of()));
		model.vars().add(new Rate(Id.of("Births"), Cell.of(1), ""));
		model.vars().add(new Auxil(Id.of("Birth rate"), Cell.of(1), null));
		model.vars().add(new Auxil(Id.of("CO2-Rate"), Cell.of(1), "kg"));
	}

	@Test
	public void testVariables() {
		check("bi|", "Birth_rate|", "Births|");
		check("2 * POP| + 1", "2 * Population| + 1");
		check("2*pop|", "2*Population|");

		// search also within the name; best matches first
		check("rate|", "Birth_rate|", "\"CO2-Rate\"|");
		check("co2|", "\"CO2-Rate\"|");

		assertEquals("Population - Stock [people]",
			proposalsOf("pop|").getFirst().label());
		assertEquals("Birth rate - Auxiliary",
			proposalsOf("birth_|").getFirst().label());
	}

	@Test
	public void testReplaceWholeWord() {
		check("2 * po|xyz + 1", "2 * Population| + 1");
		check("2 * \"birth ra|te\"", "2 * Birth_rate|");
		check("2 * \"birth ra|\"", "2 * Birth_rate|");
	}

	@Test
	public void testOpenQuotes() {
		check("2 * \"co2-|", "2 * \"CO2-Rate\"|");
		check("\"birth r|", "Birth_rate|");
		check("\"pop| + \"CO2-Rate\"", "Population| + \"CO2-Rate\"");
	}

	@Test
	public void testFunctions() {
		check("2 * sq|", "2 * SQRT(|)");
		check("sq|(4)", "SQRT|(4)");
		assertEquals("SQRT(x)", proposalsOf("sq|").getFirst().label());
	}

	@Test
	public void testKeywords() {
		check("if|", "IF | THEN  ELSE ");
		check("2 * (t|", "2 * (TIME|", "2 * (TAN(|)", "2 * (THEN|");
		check("IF Births > 2 TH|", "IF Births > 2 THEN|");

		// do not add a template when there is already one
		check("i| 2 > 1 THEN 1 ELSE 2", "INF| 2 > 1 THEN 1 ELSE 2",
			"IF| 2 > 1 THEN 1 ELSE 2");
	}

	@Test
	public void testEmptyQuery() {
		var proposals = proposalsOf("2 * |");
		assertEquals(
			4 + EqnSyntax.constants().size() + EqnFunction.all().size() + 1,
			proposals.size());
		assertEquals("Birth rate - Auxiliary", proposals.getFirst().label());
		assertEquals(proposals.size(), proposalsOf("|").size());
		assertEquals(proposals.size(), proposalsOf("{note}|").size());
	}

	@Test
	public void testNoProposals() {
		check("12|");
		check("{ bi| }");
		check("{ bi|");
		check("Births[bi|]");
		check("Births[|");
		check("Births[a, |");
		check("xyz|");

		// already complete
		check("2 * population|");
		check("pi|");
		check("2 > 1 or|");

		var proposer = new EqnProposer(model, null);
		assertTrue(proposer.at(null, 0).isEmpty());
		assertTrue(proposer.at("x", 2).isEmpty());
		assertTrue(proposer.at("x", -1).isEmpty());
	}

	@Test
	public void testAfterSubscript() {
		check("Births[a] + pop|", "Births[a] + Population|");
	}

	@Test
	public void testExcludeOwnVariable() {
		var proposals = new EqnProposer(model, Id.of("births")).at("bi", 2);
		assertEquals(1, proposals.size());
		assertEquals("Birth_rate", proposals.getFirst().text());
	}

	@Test
	public void testProposalsAreValid() {
		for (var p : proposalsOf("|")) {
			if (p.type() == Type.VARIABLE || p.type() == Type.CONSTANT) {
				var eqn = "2 * " + p.text();
				assertTrue(eqn, EqnSyntax.errorOf(eqn).isEmpty());
			}
		}
	}

	/// Every function should be described and every described function must exist.
	@Test
	public void testAllFunctionsDescribed() {
		var described = new HashSet<Id>();
		for (var f : EqnFunction.all()) {
			described.add(f.id());
		}
		// MOD is an operator in the syntax, it cannot be called as a function
		assertTrue(EqnSyntax.errorOf("MOD(5, 3)").isPresent());
		described.add(Id.of("MOD"));
		assertEquals(new EvalContext().funcNames(), described);
	}

	private void check(String input, String... expected) {
		int pos = input.indexOf('|');
		var eqn = input.replace("|", "");
		var results = proposalsOf(input).stream()
			.map(p -> {
				var applied = p.applyOn(eqn);
				int cursor = p.start() + p.cursor();
				return applied.substring(0, cursor) + "|" + applied.substring(cursor);
			})
			.toList();
		assertTrue(pos >= 0);
		if (expected.length == 0) {
			assertEquals(input, List.of(), results);
			return;
		}
		assertTrue(input + " -> " + results, results.size() >= expected.length);
		for (var e : expected) {
			assertTrue(input + " -> " + results, results.contains(e));
		}
		assertEquals(expected[0], results.getFirst());
	}

	private List<EqnProposal> proposalsOf(String input) {
		int pos = input.indexOf('|');
		return new EqnProposer(model, null).at(input.replace("|", ""), pos);
	}
}
