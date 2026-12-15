package org.openlca.sd.eqn;

/// A syntax error in an equation. The positions are character positions in the
/// equation string: `start` is inclusive, `end` is exclusive.
public record EqnError(int start, int end, String message) {
}
