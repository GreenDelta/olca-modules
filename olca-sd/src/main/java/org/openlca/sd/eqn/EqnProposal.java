package org.openlca.sd.eqn;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.openlca.commons.Strings;
import org.openlca.sd.model.Auxil;
import org.openlca.sd.model.Id;
import org.openlca.sd.model.Rate;
import org.openlca.sd.model.SdModel;
import org.openlca.sd.model.Stock;
import org.openlca.sd.model.Var;

/// A proposal for completing an equation at some position.
///
/// @param type        the type of the thing that is proposed
/// @param label       the display label
/// @param description an optional description, can be null
/// @param text        the text that should be inserted
/// @param start       the start (inclusive) of the range that is replaced
/// @param end         the end (exclusive) of the range that is replaced
/// @param cursor      the position of the cursor within the inserted text
public record EqnProposal(
	Type type,
	String label,
	String description,
	String text,
	int start,
	int end,
	int cursor
) {

	/// The order is also the display order for equally good matches.
	public enum Type {
		VARIABLE, CONSTANT, FUNCTION, KEYWORD
	}

	/// Returns the proposals for the given equation and cursor position, with the
	/// best matches first. The variable of the equation is optional; it is not
	/// proposed as it cannot be used in its own equation.
	public static List<EqnProposal> of(
		SdModel model, Id variable, String eqn, int pos
	) {
		if (model == null || eqn == null || pos < 0 || pos > eqn.length())
			return List.of();
		var word = Word.at(model, eqn, pos);
		return word != null
			? new Collector(word, eqn).collect(model, variable)
			: List.of();
	}

	/// Inserts this proposal into the given equation.
	public String applyOn(String eqn) {
		return eqn.substring(0, start) + text + eqn.substring(end);
	}

	/// The (possibly empty) word that should be completed. The query is the part
	/// before the cursor, in the canonical form of identifiers.
	private record Word(int start, int end, String query) {

		static Word of(int start, int end, String prefix) {
			var s = prefix.startsWith("\"") ? prefix.substring(1) : prefix;
			if (s.endsWith("\"")) {
				s = s.substring(0, s.length() - 1);
			}
			return new Word(start, end, Id.of(s).value());
		}

		/// Returns null if there is nothing to propose at the given position.
		static Word at(SdModel model, String eqn, int pos) {
			int gap = 0;
			boolean inSubscript = false;

			for (var token : EqnSyntax.tokensOf(eqn)) {
				if (token.start() >= pos)
					break;

				boolean isSeparator = token.type() == EqnToken.Type.SYMBOL
					|| token.type() == EqnToken.Type.COMMENT;
				if (token.end() < pos || (token.end() == pos && isSeparator)) {
					gap = token.end();
					if ("[".equals(token.text())) {
						inSubscript = true;
					} else if ("]".equals(token.text())) {
						inSubscript = false;
					}
					continue;
				}

				return switch (token.type()) {
					case VARIABLE, FUNCTION, CONSTANT, KEYWORD -> {
						// when typing a new quoted name, the closing quote could
						// belong to another name: `"my| + "other"`
						boolean isOpenQuote = token.text().startsWith("\"")
							&& pos < token.end() - 1
							&& model.vars().stream()
							.noneMatch(v -> token.id().equals(v.name()));
						yield Word.of(
							token.start(),
							isOpenQuote ? pos : token.end(),
							eqn.substring(token.start(), pos));
					}
					case NUMBER, SUBSCRIPT, SYMBOL, COMMENT -> null;
				};
			}

			if (inSubscript)
				return null;

			// unclosed quotes and comments are not covered by a token
			for (int i = gap; i < pos; i++) {
				char c = eqn.charAt(i);
				if (c == '{')
					return null;
				if (c == '"')
					return Word.of(i, pos, eqn.substring(i, pos));
			}
			return new Word(pos, pos, "");
		}
	}

	private record Match(int rank, EqnProposal proposal) {
	}

	private static class Collector {

		private static final List<String> KEYWORDS = List.of(
			"if", "then", "else", "and", "or", "not", "mod");

		private final Word word;
		private final String eqn;
		private final List<Match> matches = new ArrayList<>();

		Collector(Word word, String eqn) {
			this.word = word;
			this.eqn = eqn;
		}

		List<EqnProposal> collect(SdModel model, Id variable) {
			for (var v : model.vars()) {
				if (v.name() != null && !v.name().equals(variable)) {
					addVariable(v);
				}
			}
			addConstants();
			for (var f : EqnFunction.all()) {
				addFunction(f);
			}
			addKeywords();

			matches.sort(Comparator
				.comparingInt(Match::rank)
				.thenComparing(m -> m.proposal.type)
				.thenComparing(m -> m.proposal.label, String.CASE_INSENSITIVE_ORDER));
			var proposals = matches.stream().map(Match::proposal).toList();

			// nothing to do, if the word is already complete
			return proposals.size() == 1
				&& proposals.getFirst().applyOn(eqn).equalsIgnoreCase(eqn)
				? List.of()
				: proposals;
		}

		private void addVariable(Var v) {
			// there is no way to write such a name in an equation
			if (v.name().isNil() || v.name().label().contains("\""))
				return;

			// prefer the spelling of the user over the canonical form
			var name = EqnSyntax.nameOf(v.name());
			var text = name.startsWith("\"")
				? name
				: v.name().label().replace(' ', '_');

			var type = switch (v) {
				case Stock ignore -> "Stock";
				case Rate ignore -> "Flow";
				case Auxil ignore -> "Auxiliary";
			};
			var label = v.name().label() + " - " + type;
			if (Strings.isNotBlank(v.unit())) {
				label += " [" + v.unit() + "]";
			}
			add(rankOf(v.name().value()),
				Type.VARIABLE, label, null, text, text.length());
		}

		private void addConstants() {
			addConstant("DT", "The time step of the simulation");
			addConstant("INF", "Infinity");
			addConstant("PI", "The number pi: 3.14159...");
			addConstant("STARTTIME", "The start time of the simulation");
			addConstant("STOPTIME", "The end time of the simulation");
			addConstant("TIME", "The current time of the simulation");
		}

		private void addConstant(String name, String description) {
			add(rankOf(name.toLowerCase()),
				Type.CONSTANT, name, description, name, name.length());
		}

		private void addFunction(EqnFunction f) {
			// do not add parentheses when there are already some
			boolean isCall = eqn.substring(word.end).stripLeading().startsWith("(");
			var text = isCall ? f.name() : f.name() + "()";
			int cursor = isCall ? text.length() : text.length() - 1;
			add(rankOf(f.id().value()),
				Type.FUNCTION, f.signature(), f.description(), text, cursor);
		}

		private void addKeywords() {
			boolean hasThen = EqnSyntax.tokensOf(eqn.substring(word.end))
				.stream()
				.anyMatch(t -> t.type() == EqnToken.Type.KEYWORD
					&& t.text().equalsIgnoreCase("THEN"));
			if (!hasThen) {
				int rank = rankOf("if");
				if (rank != 2) {
					add(rank, Type.KEYWORD, "IF ... THEN ... ELSE ...",
						"Returns one of two values, depending on a condition",
						"IF  THEN  ELSE ", 3);
				}
			}
			for (var keyword : KEYWORDS) {
				if (hasThen || !keyword.equals("if")) {
					addKeyword(keyword.toUpperCase());
				}
			}
		}

		/// Simple keywords are only added when the user starts to type them.
		private void addKeyword(String keyword) {
			int rank = rankOf(keyword.toLowerCase());
			if (!word.query.isEmpty() && rank < 2) {
				add(rank, Type.KEYWORD, keyword, null, keyword, keyword.length());
			}
		}

		private int rankOf(String name) {
			if (name.equals(word.query))
				return 0;
			if (name.startsWith(word.query))
				return 1;
			// searching within names gives too many results for single characters
			// and should also not happen when a keyword, like `or`, was typed
			return word.query.length() > 1
				&& !KEYWORDS.contains(word.query)
				&& name.contains(word.query) ? 2 : -1;
		}

		private void add(
			int rank, Type type, String label, String description,
			String text, int cursor
		) {
			if (rank < 0)
				return;
			matches.add(new Match(rank, new EqnProposal(
				type, label, description, text, word.start, word.end, cursor)));
		}
	}
}
