package org.openlca.sd.eqn;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.LexerNoViableAltException;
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

	/// The names of the values that are always defined in a simulation.
	private static final Set<Id> CONSTANTS = Set.of(
		Id.of("INF"),
		Id.of("PI"),
		Id.of("DT"),
		Id.of("STARTTIME"),
		Id.of("STOPTIME"),
		Id.of("TIME"));

	private EqnSyntax() {
	}

	public static Set<Id> constants() {
		return CONSTANTS;
	}

	/// Parses the given equation. In contrast to the default behavior of the
	/// generated parser, this returns an error if the equation is not completely
	/// valid: the parser would otherwise try to recover from syntax errors, skip
	/// unknown characters, and just ignore everything that follows after a valid
	/// expression, e.g. the `y` in `2 * x y`.
	public static Res<EqnContext> parse(String eqn) {
		if (Id.isNil(eqn))
			return Res.error("empty expression provided");
		var result = ParseResult.of(eqn);
		return result.error != null
			? Res.error("syntax error in equation '" + eqn + "': "
				+ positionOf(eqn, result.error) + ": " + result.error.message())
			: Res.ok(result.tree);
	}

	/// Returns the first syntax error of the given equation, if there is any. An
	/// empty equation has no syntax errors. Note that this does not check if the
	/// variables and functions in the equation exist.
	public static Optional<EqnError> errorOf(String eqn) {
		return Id.isNil(eqn)
			? Optional.empty()
			: Optional.ofNullable(ParseResult.of(eqn).error);
	}

	/// Splits the given equation into its tokens. This also works for incomplete
	/// equations. Whitespaces and invalid characters are not covered by a token.
	public static List<EqnToken> tokensOf(String eqn) {
		if (Id.isNil(eqn))
			return List.of();

		var lexer = new EqnLexer(CharStreams.fromString(eqn));
		lexer.removeErrorListeners();
		var raw = lexer.getAllTokens();
		var tokens = new ArrayList<EqnToken>(raw.size());

		int pos = 0;
		boolean inSubscript = false;
		for (int i = 0; i < raw.size(); i++) {
			var token = raw.get(i);
			var text = token.getText();
			int start = offsetOf(eqn, token.getStartIndex());
			int end = offsetOf(eqn, token.getStopIndex() + 1);

			addComments(eqn, pos, start, tokens);
			pos = end;

			var type = switch (token.getType()) {
				case EqnLexer.NUMBER -> EqnToken.Type.NUMBER;
				case EqnLexer.ID -> {
					if (inSubscript)
						yield EqnToken.Type.SUBSCRIPT;
					if (i + 1 < raw.size() && "(".equals(raw.get(i + 1).getText()))
						yield EqnToken.Type.FUNCTION;
					yield CONSTANTS.contains(Id.of(text))
						? EqnToken.Type.CONSTANT
						: EqnToken.Type.VARIABLE;
				}
				// operators like MOD have also a symbolic form
				default -> Character.isLetter(text.charAt(0))
					? EqnToken.Type.KEYWORD
					: EqnToken.Type.SYMBOL;
			};

			if ("[".equals(text)) {
				inSubscript = true;
			} else if ("]".equals(text)) {
				inSubscript = false;
			}
			tokens.add(new EqnToken(type, start, end, text));
		}
		addComments(eqn, pos, eqn.length(), tokens);
		return tokens;
	}

	/// The lexer skips comments, so we need to search them between the tokens.
	private static void addComments(
		String eqn, int from, int to, List<EqnToken> tokens
	) {
		int pos = from;
		while (pos < to) {
			int start = eqn.indexOf('{', pos);
			if (start < 0 || start >= to)
				return;
			int end = eqn.indexOf('}', start) + 1;
			if (end <= 0 || end > to)
				return;
			tokens.add(new EqnToken(
				EqnToken.Type.COMMENT, start, end, eqn.substring(start, end)));
			pos = end;
		}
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

	/// The positions in the lexer are code points, but we need the positions in
	/// the string. These are different when there are, for example, emojis in it.
	private static int offsetOf(String eqn, int codePoint) {
		int count = eqn.codePointCount(0, eqn.length());
		return eqn.offsetByCodePoints(0, Math.clamp(codePoint, 0, count));
	}

	private static String positionOf(String eqn, EqnError error) {
		int line = 1;
		int column = 1;
		for (int i = 0; i < error.start(); i++) {
			if (eqn.charAt(i) == '\n') {
				line++;
				column = 1;
			} else {
				column++;
			}
		}
		return "line " + line + ", column " + column;
	}

	private record ParseResult(EqnContext tree, EqnError error) {

		static ParseResult of(String eqn) {
			var listener = new FirstError(eqn);
			var lexer = new EqnLexer(CharStreams.fromString(eqn));
			lexer.removeErrorListeners();
			lexer.addErrorListener(listener);
			var tokens = new CommonTokenStream(lexer);
			var parser = new EqnParser(tokens);
			parser.removeErrorListeners();
			parser.addErrorListener(listener);

			var tree = parser.eqn();
			if (listener.error == null && tokens.LA(1) != Token.EOF) {
				listener.push(tokens.LT(1));
			}
			return new ParseResult(tree, listener.error);
		}
	}

	private static class FirstError extends BaseErrorListener {

		private final String eqn;
		private EqnError error;

		private FirstError(String eqn) {
			this.eqn = eqn;
		}

		@Override
		public void syntaxError(
			Recognizer<?, ?> recognizer, Object symbol, int line, int column,
			String msg, RecognitionException e
		) {
			if (error != null)
				return;
			if (symbol instanceof Token token) {
				push(token);
				return;
			}

			// the lexer could not read something
			int start = e instanceof LexerNoViableAltException le
				? offsetOf(eqn, le.getStartIndex())
				: 0;
			int end = e != null && e.getInputStream() != null
				? offsetOf(eqn, e.getInputStream().index() + 1)
				: eqn.length();
			error = switch (eqn.charAt(start)) {
				case '"' -> new EqnError(start, end, "missing closing quote");
				case '{' -> new EqnError(start, end, "missing end of comment");
				default -> new EqnError(start, end,
					"invalid input '" + eqn.substring(start, end) + "'");
			};
		}

		private void push(Token token) {
			if (token.getType() != Token.EOF) {
				error = new EqnError(
					offsetOf(eqn, token.getStartIndex()),
					offsetOf(eqn, token.getStopIndex() + 1),
					"unexpected input '" + token.getText() + "'");
				return;
			}
			// mark the last visible character
			int end = eqn.stripTrailing().length();
			error = new EqnError(
				Math.max(0, end - 1), end, "unexpected end of equation");
		}
	}
}
