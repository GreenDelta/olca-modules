package org.openlca.sd.model;

import java.util.ArrayList;
import java.util.List;

public class LcaSetup {

	private EntityRef impactMethod;
	private boolean withRegionalization;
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

	public List<SystemBinding> systemBindings() {
		return systemBindings;
	}
}
