package org.openlca.sd.eqn;

import static org.junit.Assert.*;

import org.junit.Test;
import org.openlca.sd.model.Id;

public class EqnSyntaxTest {

	private final Interpreter interpreter = Interpreter.of(
		new EvalContext()
			.bind("x", 3)
			.bind("y", 4)
			.bind("my var", 5)
			.bind("Wärme", 6)
			.bind("CO₂", 7)
			.bind("CO2-Rate", 8));

	@Test
	public void testValidEquations() {
		check(6, "2 * x");
		check(6, "  2 * x \n ");
		check(6, "2 * { a comment } x { another comment }");
		check(9, "my_Var + \"y\"");
		check(4, "IF x > 5 THEN x\nELSE y");
	}

	@Test
	public void testUnicodeNames() {
		check(12, "Wärme * 2");
		check(12, "\"wärme\" * 2");
		check(14, "2*CO₂");
	}

	@Test
	public void testIgnoredInputIsAnError() {
		checkError("2 * x y", "line 1, column 7", "'y'");
		checkError("x 2", "line 1, column 3");
		checkError("(x + y))", "line 1, column 8");
		checkError("x +\ny y", "line 2, column 3");
	}

	@Test
	public void testUnknownCharsAreErrors() {
		checkError("x # 2", "line 1, column 3", "#");
		checkError("x * 2 ;", "line 1, column 7", ";");
		checkError("\"x", "line 1, column 1");
	}

	@Test
	public void testIncompleteEquations() {
		checkError("2 * (x + ", "unexpected end of equation");
		checkError("2 *", "unexpected end of equation");
		checkError("MAX(x, ", "unexpected end of equation");
		checkError("IF x > 2 THEN y", "unexpected end of equation");
		checkError("{ only a comment }", "unexpected end of equation");
		checkError("* 2");
		checkError("");
		checkError(null);
	}

	@Test
	public void testNameOf() {
		checkName("x", "x");
		checkName("My Var", "my_var");
		checkName("Wärme", "wärme");
		checkName("CO₂", "co₂");
		checkName("time_2", "time_2");

		// these need to be quoted
		checkName("CO2-Rate", "\"CO2-Rate\"");
		checkName("Births / year", "\"Births / year\"");
		checkName("2nd flow", "\"2nd flow\"");
		checkName("42", "\"42\"");
		checkName("Mod", "\"Mod\"");
		checkName("if", "\"if\"");
		checkName("a.b", "\"a.b\"");

		assertEquals("", EqnSyntax.nameOf(null));
		assertEquals("", EqnSyntax.nameOf(Id.of("")));
	}

	private void checkName(String name, String expected) {
		var id = Id.of(name);
		var eqnName = EqnSyntax.nameOf(id);
		assertEquals(expected, eqnName);
		// it must be the same identifier when used in an equation
		var vars = Interpreter.varsOf("2 * " + eqnName + " + 1").orElseThrow();
		assertEquals(1, vars.size());
		assertEquals(id, vars.getFirst());
	}

	private void check(double expected, String eqn) {
		var value = interpreter.eval(eqn).orElseThrow();
		assertEquals(eqn, expected, value.asNum(), 1e-16);
	}

	private void checkError(String eqn, String... parts) {
		var res = interpreter.eval(eqn);
		assertTrue("should be an error: " + eqn, res.isError());
		for (var part : parts) {
			assertTrue("expected '" + part + "' in: " + res.error(),
				res.error().contains(part));
		}
	}
}
