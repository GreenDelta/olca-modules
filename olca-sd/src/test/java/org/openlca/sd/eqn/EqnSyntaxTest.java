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

	@Test
	public void testTokens() {
		checkTokens("IF a > PI THEN MAX(b, 1.5) ELSE \"my Var\" {note}",
			"KEYWORD:IF", "VARIABLE:a", "SYMBOL:>", "CONSTANT:PI",
			"KEYWORD:THEN", "FUNCTION:MAX", "SYMBOL:(", "VARIABLE:b", "SYMBOL:,",
			"NUMBER:1.5", "SYMBOL:)", "KEYWORD:ELSE", "VARIABLE:\"my Var\"",
			"COMMENT:{note}");
		checkTokens("{a}{b} x[i, 2] % y mod time",
			"COMMENT:{a}", "COMMENT:{b}", "VARIABLE:x", "SYMBOL:[",
			"SUBSCRIPT:i", "SYMBOL:,", "NUMBER:2", "SYMBOL:]", "SYMBOL:%",
			"VARIABLE:y", "KEYWORD:mod", "CONSTANT:time");

		// braces in quoted names are not comments
		checkTokens("\"a {b}\" + c", "VARIABLE:\"a {b}\"", "SYMBOL:+", "VARIABLE:c");

		// incomplete equations and invalid characters
		checkTokens("2 * MAX(x, ",
			"NUMBER:2", "SYMBOL:*", "FUNCTION:MAX", "SYMBOL:(", "VARIABLE:x",
			"SYMBOL:,");
		checkTokens("x # y {z", "VARIABLE:x", "VARIABLE:y");
		checkTokens("\"😀 x\" + y {😀} * z",
			"VARIABLE:\"😀 x\"", "SYMBOL:+", "VARIABLE:y",
			"COMMENT:{😀}", "SYMBOL:*", "VARIABLE:z");

		checkTokens("");
		checkTokens(null);
	}

	private void checkTokens(String eqn, String... expected) {
		var tokens = EqnSyntax.tokensOf(eqn);
		var strings = new String[tokens.size()];
		int pos = 0;
		for (int i = 0; i < strings.length; i++) {
			var t = tokens.get(i);
			// the positions must be ordered and match the text
			assertTrue(t.start() >= pos);
			assertEquals(t.text(), eqn.substring(t.start(), t.end()));
			pos = t.end();
			strings[i] = t.type() + ":" + t.text();
		}
		assertArrayEquals(expected, strings);
	}

	@Test
	public void testErrorPositions() {
		checkErrorAt("2 * x yz + 1", "yz");
		checkErrorAt("x # 2", "#");
		checkErrorAt("2 * (x + ", "+");
		checkErrorAt("a * \"my var", "\"my var");
		checkErrorAt("a {my var", "{my var");
		checkErrorAt("\"😀\" * ) + 1", ")");
		assertTrue(EqnSyntax.errorOf("2 * x").isEmpty());
		assertTrue(EqnSyntax.errorOf("").isEmpty());
		assertTrue(EqnSyntax.errorOf(null).isEmpty());
	}

	private void checkErrorAt(String eqn, String expected) {
		var error = EqnSyntax.errorOf(eqn).orElseThrow();
		assertEquals(expected, eqn.substring(error.start(), error.end()));
	}

	@Test
	public void testPredefinedNames() {
		var funcs = new EvalContext().funcNames();
		for (var name : new String[]{"max", "ACOS", "ARCCOS", "init"}) {
			assertTrue(name, funcs.contains(Id.of(name)));
		}
		assertFalse(funcs.contains(Id.of("x")));
		assertTrue(EqnSyntax.constants().contains(Id.of("time")));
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
