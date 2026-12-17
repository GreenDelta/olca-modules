package org.openlca.sd.model;

import java.util.ArrayList;
import java.util.List;

public class LcaSetup {

	private EntityRef impactMethod;
	private boolean withRegionalization;
	private boolean withCosts;
	private final List<VarBinding> paramBindings = new ArrayList<>();
	private final List<SystemBinding> systemBindings = new ArrayList<>();

	public EntityRef impactMethod() {
		return impactMethod;
	}

	public void impactMethod(EntityRef impactMethod) {
		this.impactMethod = impactMethod;
	}

	/// If true, regionalized results are calculated for all product systems of
	/// the model.
	public boolean withRegionalization() {
		return withRegionalization;
	}

	public void withRegionalization(boolean withRegionalization) {
		this.withRegionalization = withRegionalization;
	}

	/// If true, the net costs are calculated for all product systems of the
	/// model.
	public boolean withCosts() {
		return withCosts;
	}

	public void withCosts(boolean withCosts) {
		this.withCosts = withCosts;
	}

	/// The bindings of global parameters and parameters of the impact categories
	/// of the LCIA method. They are applied on all product systems of the model
	/// but can be overwritten in the bindings of a product system.
	public List<VarBinding> paramBindings() {
		return paramBindings;
	}

	public List<SystemBinding> systemBindings() {
		return systemBindings;
	}

	/// Returns the (modifiable) lists of all parameter bindings in this setup:
	/// the bindings of the setup itself and of each product system.
	public List<List<VarBinding>> allParamBindings() {
		var all = new ArrayList<List<VarBinding>>();
		all.add(paramBindings);
		for (var b : systemBindings) {
			all.add(b.varBindings());
		}
		return all;
	}

	/// Returns true if nothing is defined in this setup. In this case, it does
	/// not need to be stored.
	boolean isEmpty() {
		return impactMethod == null
			&& !withRegionalization
			&& !withCosts
			&& paramBindings.isEmpty()
			&& systemBindings.isEmpty();
	}
}
