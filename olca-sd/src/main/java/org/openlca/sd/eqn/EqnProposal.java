package org.openlca.sd.eqn;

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

	/// Inserts this proposal into the given equation.
	public String applyOn(String eqn) {
		return eqn.substring(0, start) + text + eqn.substring(end);
	}
}
