package org.openlca.sd.model;

import java.util.ArrayList;
import java.util.List;

public class LcaSetup {

	private EntityRef impactMethod;
	private boolean withRegionalization;
	private boolean withCosts;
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

	public List<SystemBinding> systemBindings() {
		return systemBindings;
	}

	/// Returns true if nothing is defined in this setup. In this case, it does
	/// not need to be stored.
	boolean isEmpty() {
		return impactMethod == null
			&& !withRegionalization
			&& !withCosts
			&& systemBindings.isEmpty();
	}
}
