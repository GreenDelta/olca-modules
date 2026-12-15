package org.openlca.sd.eqn;

import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;
import org.openlca.commons.Res;
import org.openlca.sd.eqn.generated.EqnLexer;
import org.openlca.sd.eqn.generated.EqnParser;
import org.openlca.sd.eqn.generated.EqnParser.EqnContext;
import org.openlca.sd.model.Id;

/// Utility functions related to the syntax of equations.
public class EqnSyntax {

	private EqnSyntax() {
	}

	/// Parses the given equation. In contrast to the default behavior of the
	/// generated parser, this returns an error if the equation is not completely
	/// valid: the parser would otherwise try to recover from syntax errors, skip
	/// unknown characters, and just ignore everything that follows after a valid
	/// expression, e.g. the `y` in `2 * x y`.
	public static Res<EqnContext> parse(String eqn) {
		if (Id.isNil(eqn))
			return Res.error("empty expression provided");

		var errors = new FirstError();
		var lexer = new EqnLexer(CharStreams.fromString(eqn));
		lexer.removeErrorListeners();
		lexer.addErrorListener(errors);
		var tokens = new CommonTokenStream(lexer);
		var parser = new EqnParser(tokens);
		parser.removeErrorListeners();
		parser.addErrorListener(errors);

		var tree = parser.eqn();
		if (errors.message == null) {
			var next = tokens.LT(1);
			if (next.getType() != Token.EOF) {
				errors.push(next.getLine(), next.getCharPositionInLine(),
					"unexpected input '" + next.getText() + "'");
			}
		}

		return errors.message != null
			? Res.error("syntax error in equation '" + eqn + "': " + errors.message)
			: Res.ok(tree);
	}

	/// Returns the given identifier in a form in which it can be used in an
	/// equation. The canonical value is returned when this is a plain name in the
	/// equation syntax. Otherwise, the name is quoted, e.g. `"CO2-Rate"`, as it
	/// would be read as something different, like a subtraction.
	public static String nameOf(Id id) {
		if (id == null || id.isNil())
			return "";
		return isPlainName(id.value())
			? id.value()
			: '"' + id.label() + '"';
	}

	private static boolean isPlainName(String name) {
		var lexer = new EqnLexer(CharStreams.fromString(name));
		lexer.removeErrorListeners();
		var first = lexer.nextToken();
		return first.getType() == EqnLexer.ID
			&& first.getText().equals(name);
	}

	private static class FirstError extends BaseErrorListener {

		private String message;

		@Override
		public void syntaxError(
			Recognizer<?, ?> recognizer, Object symbol, int line, int column,
			String msg, RecognitionException e
		) {
			var text = symbol instanceof Token token && token.getType() == Token.EOF
				? "unexpected end of equation"
				: msg;
			push(line, column, text);
		}

		private void push(int line, int column, String text) {
			if (message != null)
				return;
			message = "line " + line + ", column " + (column + 1) + ": " + text;
		}
	}
}
