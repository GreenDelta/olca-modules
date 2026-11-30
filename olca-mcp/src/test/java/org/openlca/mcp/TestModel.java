package org.openlca.mcp;

import org.openlca.core.database.IDatabase;
import org.openlca.core.model.Flow;
import org.openlca.core.model.FlowProperty;
import org.openlca.core.model.ImpactCategory;
import org.openlca.core.model.ImpactMethod;
import org.openlca.core.model.Process;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.model.UnitGroup;

/// A small model for calculation tests: 1 kg steel emits 2 kg CO2 and needs
/// 0.5 MJ electricity, which emits 0.25 kg CO2 per MJ; the GWP factor of CO2
/// is 1, so the result for 1 kg steel is 2.125 kg CO2 eq.
record TestModel(
	ProductSystem system, ImpactMethod method, ImpactCategory gwp,
	Flow co2) {

	static TestModel create(IDatabase db) {
		var mass = db.insert(UnitGroup.of("Mass units", "kg"));
		var massProp = db.insert(FlowProperty.of("Mass", mass));
		var energy = db.insert(UnitGroup.of("Energy units", "MJ"));
		var energyProp = db.insert(FlowProperty.of("Energy", energy));

		var steel = db.insert(Flow.product("Steel", massProp));
		var electricity = db.insert(Flow.product("Electricity", energyProp));
		var co2 = db.insert(Flow.elementary("CO2", massProp));

		var power = Process.of("Power plant", electricity);
		power.output(co2, 0.25);
		power = db.insert(power);

		var mill = Process.of("Steel mill", steel);
		mill.output(co2, 2);
		var input = mill.input(electricity, 0.5);
		input.defaultProviderId = power.id;
		mill = db.insert(mill);

		var gwp = ImpactCategory.of("GWP", "kg CO2 eq");
		gwp.factor(co2, 1);
		gwp = db.insert(gwp);
		var method = db.insert(ImpactMethod.of("Test method").add(gwp));

		var system = ProductSystem.of(mill);
		system.link(power, mill);
		system = db.insert(system);
		return new TestModel(system, method, gwp, co2);
	}
}
