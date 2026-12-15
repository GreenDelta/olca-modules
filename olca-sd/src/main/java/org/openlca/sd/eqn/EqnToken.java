package org.openlca.sd.eqn;

import org.openlca.sd.model.Id;

/// A part of an equation with a specific meaning. The positions are character
/// positions in the equation string: `start` is inclusive, `end` is exclusive.
public record EqnToken(Type type, int start, int end, String text) {

	public enum Type {

		VARIABLE,

		/// The name of a function in a function call.
		FUNCTION,

		/// A predefined name like `PI` or `TIME`.
		CONSTANT,

		/// The name of an element in an array access, like `i` in `x[i]`.
		SUBSCRIPT,

		/// Words with a special meaning, like `IF` or `AND`.
		KEYWORD,

		NUMBER,

		/// Operators, parentheses, separators etc.
		SYMBOL,

		COMMENT
	}

	/// Returns the identifier of this token. This only makes sense for tokens
	/// that are names: variables, functions, constants, and subscripts.
	public Id id() {
		return Id.of(text);
	}
}
