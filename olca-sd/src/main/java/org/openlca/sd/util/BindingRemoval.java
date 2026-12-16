package org.openlca.sd.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.openlca.sd.model.Id;
import org.openlca.sd.model.SdModel;
import org.openlca.sd.model.VarBinding;

/// Removes all parameter bindings of a variable from a model, in the general
/// setup and in the product systems. This should be done when a variable is
/// deleted. The removed bindings can be restored again.
public class BindingRemoval {

	private final List<Removed> removed = new ArrayList<>();

	private BindingRemoval() {
	}

	public static BindingRemoval run(SdModel model, Id variable) {
		var removal = new BindingRemoval();
		if (model == null || variable == null)
			return removal;
		for (var bindings : model.lca().allParamBindings()) {
			bindings.removeIf(b -> {
				if (!Objects.equals(variable, b.varId()))
					return false;
				removal.removed.add(new Removed(bindings, b));
				return true;
			});
		}
		return removal;
	}

	public void undo() {
		for (var r : removed) {
			r.bindings.add(r.binding);
		}
		removed.clear();
	}

	private record Removed(List<VarBinding> bindings, VarBinding binding) {
	}
}
