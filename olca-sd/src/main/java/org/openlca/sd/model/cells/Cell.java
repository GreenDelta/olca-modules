package org.openlca.sd.model.cells;

import org.openlca.commons.Res;
import org.openlca.sd.model.Id;
import org.openlca.sd.eqn.Interpreter;
import org.openlca.sd.model.Tensor;

/// The possible types of a tensor cell entry.
public sealed interface Cell permits
	EmptyCell,
	TensorCell,
	NumCell,
	EqnCell,
	LookupCell,
	LookupEqnCell,
	TensorEqnCell,
	NonNegativeCell {

	Res<Cell> eval(Interpreter interpreter);

	static Cell of(double num) {
		return new NumCell(num);
	}

	static Cell of(Tensor tensor) {
		return tensor != null
			? new TensorCell(tensor)
			: empty();
	}

	/// There is no boolean type in XMILE: logical values are just numbers, with
	/// `1` for `true` and `0` for `false`.
	static Cell of(boolean b) {
		return new NumCell(b ? 1 : 0);
	}

	static Cell of(String eqn) {
		return Id.isNil(eqn) ? Cell.empty() : new EqnCell(eqn);
	}

	static Cell empty() {
		return EmptyCell.get();
	}

	default boolean isEmpty() {
		return this instanceof EmptyCell;
	}

	default boolean isTensorCell() {
		return this instanceof TensorCell;
	}

	default boolean isNumCell() {
		return this instanceof NumCell;
	}

	default boolean isEqnCell() {
		return this instanceof EqnCell;
	}

	default TensorCell asTensorCell() {
		if (this instanceof TensorCell cell)
			return cell;
		throw new IllegalStateException("is not a TensorCell");
	}

	default double asNum() {
		if (!(this instanceof NumCell(double  num)))
			throw new IllegalStateException("Not a numeric cell: " + this);
		return num;
	}

	/// Returns the logical value of a numeric cell: all non-zero values are
	/// `true`, while zero is `false`.
	default boolean asBool() {
		return asNum() != 0;
	}
}
