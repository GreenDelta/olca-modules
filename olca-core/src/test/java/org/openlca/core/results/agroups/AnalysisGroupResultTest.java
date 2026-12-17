package org.openlca.core.results.agroups;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.openlca.core.Tests;
import org.openlca.core.database.IDatabase;
import org.openlca.core.math.SystemCalculator;
import org.openlca.core.matrix.ProductSystemBuilder;
import org.openlca.core.matrix.linking.LinkingConfig;
import org.openlca.core.model.AnalysisGroup;
import org.openlca.core.model.CalculationSetup;
import org.openlca.core.model.Currency;
import org.openlca.core.model.Flow;
import org.openlca.core.model.FlowProperty;
import org.openlca.core.model.FlowType;
import org.openlca.core.model.ImpactCategory;
import org.openlca.core.model.ImpactMethod;
import org.openlca.core.model.Process;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.model.RootEntity;
import org.openlca.core.model.UnitGroup;
import org.openlca.core.model.descriptors.Descriptor;

public class AnalysisGroupResultTest {

	private final IDatabase db = Tests.getDb();
	private ImpactMethod method;
	private Flow elem;
	private FlowProperty mass;

	/// The total impact result of the last calculation in `resultOf`.
	private double total;

	@Before
	public void setup() {
		var units = UnitGroup.of("Mass units", "kg");
		mass = FlowProperty.of("Mass", units);
		elem = Flow.elementary("e", mass);
		var i = ImpactCategory.of("I");
		i.factor(elem, 1);
		method = ImpactMethod.of("M");
		method.impactCategories.add(i);
		db.insert(units, mass, elem, i, method);
	}

	@After
	public void cleanup() {
		var entities = List.of(
			method,
			method.impactCategories.getFirst(),
			elem,
			mass,
			mass.unitGroup
		);
		for (var e : entities) {
			db.delete(e);
		}
	}

	/// ```
	///       +- #A1 -- P
	/// Root -+
	///       +- #A2 -- Q
	///```
	@Test
	public void testSimple() {
		var root = processOf("Root");
		var a1 = processOf("#A1");
		var a2 = processOf("#A2");
		var p = processOf("P");
		var q = processOf("Q");
		link(root, a1, 1);
		link(root, a2, 1);
		link(a1, p, 1);
		link(a2, q, 1);

		var system = systemOf(root);
		var result = resultOf(system);
		delete(system);

		check(result, Map.of(
			"A1", 2.0,
			"A2", 2.0,
			"Top", 1.0
		));
	}

	/// ```
	///
	///       +- P -- Q
	/// Root -+
	///       +- #A1 --- S
	///```
	@Test
	public void testTopBranch() {
		var root = processOf("Root");
		var p = processOf("P");
		link(root, p, 1);
		link(p, processOf("Q"), 1);
		var a1 = processOf("#A1");
		link(root, a1, 1);
		link(a1, processOf("S"), 1);

		var system = systemOf(root);
		var result = resultOf(system);
		delete(system);
		check(result, Map.of(
			"Top", 3.0,
			"A1", 2.0
		));
	}


	/// ```
	///       +- Q -- #B1 -- R -+
	/// Root -+                 +- #A1 -- S
	///       +- T -- #B2 -- U -+
	///```
	@Test
	public void testJointChain() {
		var root = processOf("Root");
		var q = processOf("Q");
		var b1 = processOf("#B1");
		var r = processOf("R");
		var a1 = processOf("#A1");
		var s = processOf("S");
		var t = processOf("T");
		var b2 = processOf("#B2");
		var u = processOf("U");

		link(root, q, 1);
		link(root, t, 1);
		link(q, b1, 1);
		link(t, b2, 1);
		link(b1, r, 1);
		link(b2, u, 1);
		link(r, a1, 1);
		link(u, a1, 0.5);
		link(a1, s, 1);

		var system = systemOf(root);
		var result = resultOf(system);
		delete(system);

		check(result, Map.of(
			"A1", 3.0,
			"B1", 2.0,
			"B2", 2.0,
			"Top", 3.0
		));
	}

	/// ```
	///       +- #A1 (x2)
	/// Root -+
	///       +- #A2
	///```
	/// Here, Root has two inputs of the same product from #A1 (double link).
	@Test
	public void testDoubleLink() {
		var root = processOf("Root");
		var a1 = processOf("#A1");
		var a2 = processOf("#A2");

		link(root, a1, 1);
		link(root, a1, 1);  // double link: same provider, same flow
		link(root, a2, 1);

		var system = systemOf(root);
		var result = resultOf(system);
		delete(system);

		check(result, Map.of(
			"A1", 2.0,
			"A2", 1.0,
			"Top", 1.0
		));
	}

	/// ```
	///                +-----------+
	/// Root -- #B1 -- P -- #A1 -- S
	///
	/// ```
	@Test
	public void testSimpleBranchLoop() {
		var root = processOf("Root");
		var b1 = processOf("#B1");
		var p = processOf("P");
		var a1 = processOf("#A1");
		var s = processOf("S");

		link(root, b1, 1);
		link(b1, p, 1);
		link(p, a1, 1);
		link(a1, s, 1);
		link(s, p, 0.5);

		var system = systemOf(root);
		var result = resultOf(system);
		delete(system);
		check(result, Map.of(
			"Top", 1.0,
			"B1", 2.0,
			"A1", 5.0
		));
	}

	/// ```
	///       +- R1 -+
	/// Root -+      +- P -- #A1
	///       +- R2 -+
	///```
	/// P is not grouped and has multiple consumers that are also not grouped.
	@Test
	public void testSharedUngroupedProvider() {
		var root = processOf("Root");
		var r1 = processOf("R1");
		var r2 = processOf("R2");
		var p = processOf("P");
		var a1 = processOf("#A1");
		link(root, r1, 1);
		link(root, r2, 1);
		link(r1, p, 1);
		link(r2, p, 1);
		link(p, a1, 1);

		var system = systemOf(root);
		var result = resultOf(system);
		delete(system);

		check(result, Map.of(
			"Top", 5.0,
			"A1", 2.0
		));
	}

	/// ```
	///          +-------+
	/// Root -- #A1 -- #B1
	///```
	@Test
	public void testLoopBetweenGroups() {
		var root = processOf("Root");
		var a1 = processOf("#A1");
		var b1 = processOf("#B1");
		link(root, a1, 1);
		link(a1, b1, 1);
		link(b1, a1, 0.5);

		var system = systemOf(root);
		var result = resultOf(system);
		delete(system);

		check(result, Map.of(
			"Top", 1.0,
			"A1", 2.0,
			"B1", 2.0
		));
	}

	/// ```
	/// Root -- #A1 -- P -- #B1 -- Q -- #A1 (another process) -- S
	///```
	@Test
	public void testNestedGroups() {
		var root = processOf("Root");
		var a1 = processOf("#A1");
		var p = processOf("P");
		var b1 = processOf("#B1");
		var q = processOf("Q");
		var a1b = processOf("#A1");
		var s = processOf("S");
		link(root, a1, 1);
		link(a1, p, 1);
		link(p, b1, 1);
		link(b1, q, 1);
		link(q, a1b, 1);
		link(a1b, s, 1);

		var system = systemOf(root);
		var result = resultOf(system);
		delete(system);

		check(result, Map.of(
			"Top", 1.0,
			"A1", 4.0,
			"B1", 2.0
		));
	}

	/// 243 links in the paths to the grouped processes.
	@Test
	public void testMaterials22() {
		testMaterials(22);
	}

	/// 265 links in the paths to the grouped processes.
	@Test
	public void testMaterials24() {
		testMaterials(24);
	}

	/// ```
	///                +- Material 1 -+- 5 x #A1
	/// Root -- List --+- ...         |
	///                +- Material n -+- 5 x #B1
	///```
	/// Each material is linked to each of the 10 grouped processes.
	private void testMaterials(int n) {
		var root = processOf("Root");
		var list = processOf("List");
		link(root, list, 1);
		var modules = new ArrayList<Process>();
		for (int i = 0; i < 5; i++) {
			modules.add(processOf("#A1"));
			modules.add(processOf("#B1"));
		}
		for (int i = 0; i < n; i++) {
			var material = processOf("Material " + i);
			link(list, material, 1);
			for (var module : modules) {
				link(material, module, 1);
			}
		}

		var system = systemOf(root);
		assertEquals(1 + n + 10 * n, system.processLinks.size());
		var result = resultOf(system);
		delete(system);

		check(result, Map.of(
			"Top", 2.0 + n,
			"A1", 5.0 * n,
			"B1", 5.0 * n
		));
	}

	/// ```
	/// Car -+- #X Steel -+- Coal
	///      |            +- #Y Electricity -- Coal
	///      +- #Y Electricity
	///```
	@Test
	public void testSupplyChain() {
		var car = processOf("Car", 2);
		var steel = processOf("Steel #X", 4);
		var electricity = processOf("Electricity #Y", 5);
		var coal = processOf("Coal", 1);
		link(car, steel, 2);
		link(car, electricity, 3);
		link(steel, coal, 2);
		link(steel, electricity, 1);
		link(electricity, coal, 1);

		var system = systemOf(car);
		var result = resultOf(system);
		delete(system);

		check(result, Map.of(
			"Top", 2.0,
			"X", 12.0,
			"Y", 30.0
		));
	}

	/// ```
	/// #X -- P -- #Y -- #X (another process)
	///```
	@Test
	public void testGroupedReference() {
		var root = processOf("Root #X");
		var p = processOf("P");
		var y = processOf("#Y");
		var x = processOf("#X");
		link(root, p, 1);
		link(p, y, 1);
		link(y, x, 1);

		var system = systemOf(root);
		var result = resultOf(system);
		delete(system);

		check(result, Map.of(
			"X", 3.0,
			"Y", 1.0
		));
	}

	/// ```
	///  +--------------+
	/// Root -- #A1 -- P
	///```
	/// The reference process always belongs to the top group. Each unit of it
	/// requires another 0.5 units of itself, so that it produces 2 units.
	@Test
	public void testLoopToReference() {
		var root = processOf("Root");
		var a1 = processOf("#A1");
		var p = processOf("P");
		link(root, a1, 1);
		link(a1, p, 1);
		link(p, root, 0.5);

		var system = systemOf(root);
		var result = resultOf(system);
		delete(system);

		check(result, Map.of(
			"Top", 2.0,
			"A1", 4.0
		));
	}

	/// ```
	/// Root -- #A1 -- V (waste) -- #C2 (waste) -- P
	///```
	/// Waste treatments have a negative value on the diagonal.
	@Test
	public void testWasteTreatment() {
		var root = processOf("Root");
		var a1 = processOf("#A1");
		var v = wasteProcessOf("V");
		var c2 = wasteProcessOf("#C2");
		var p = processOf("P");
		link(root, a1, 1);
		link(a1, v, 2);
		link(v, c2, 1.5);
		link(c2, p, 0.5);

		var system = systemOf(root);
		var result = resultOf(system);
		delete(system);

		check(result, Map.of(
			"Top", 1.0,
			"A1", 3.0,
			"C2", 4.5
		));
	}

	/// ```
	///       +------- p1 --+
	/// Root -+             P -- #B1
	///       +- #A1 - p2 --+
	///```
	/// P has two products, that are used in different groups.
	@Test
	public void testMultiProduct() {
		var root = processOf("Root");
		var a1 = processOf("#A1");
		var p = processOf("P");
		var b1 = processOf("#B1");
		var p2 = db.insert(Flow.product("p2", mass));
		p.output(p2, 1);
		p = db.update(p);

		link(root, p, 1);
		link(root, a1, 1);
		link(a1, p2, 3);
		link(p, b1, 1);

		var system = systemOf(root);
		var result = resultOf(system);
		delete(system);
		db.delete(p2);

		check(result, Map.of(
			"Top", 2.0,
			"A1", 4.0,
			"B1", 4.0
		));
	}

	/// The same as `testSimple` but with another demand.
	@Test
	public void testDemand() {
		var root = processOf("Root");
		var a1 = processOf("#A1");
		var p = processOf("P");
		link(root, a1, 2);
		link(a1, p, 1);

		var system = systemOf(root);
		system.targetAmount = 2.5;
		system = db.update(system);
		var result = resultOf(system);
		delete(system);

		check(result, Map.of(
			"Top", 2.5,
			"A1", 10.0
		));
	}

	/// When groups are defined but not reachable, everything goes to the top.
	@Test
	public void testUnreachableGroup() {
		var root = processOf("Root");
		var p = processOf("P");
		var a1 = processOf("#A1");
		link(root, p, 1);

		var system = systemOf(root);
		var group = new AnalysisGroup();
		group.name = "A1";
		group.processes.add(a1.id);
		system.analysisGroups.add(group);
		system = db.update(system);
		var result = resultOf(system);
		delete(system);
		db.delete(a1, a1.quantitativeReference.flow);

		check(result, Map.of("Top", 2.0));
	}

	@Test
	public void testNoGroups() {
		var root = processOf("Root");
		link(root, processOf("P"), 1);
		var system = systemOf(root);

		// groups without names or processes are ignored
		var unnamed = new AnalysisGroup();
		unnamed.name = " ";
		unnamed.processes.add(root.id);
		var empty = new AnalysisGroup();
		empty.name = "A1";
		system.analysisGroups.addAll(List.of(unnamed, empty));
		system = db.update(system);

		var setup = CalculationSetup.of(system).withImpactMethod(method);
		var result = new SystemCalculator(db).calculate(setup);
		var groups = AnalysisGroupResult.of(system, result);
		delete(system);

		assertTrue(groups.isEmpty());
		var impact = Descriptor.of(method.impactCategories.getFirst());
		assertTrue(groups.getResultsOf(impact).isEmpty());
		assertTrue(AnalysisGroupResult.empty().isEmpty());
		assertTrue(AnalysisGroupResult.of(system, null).isEmpty());
	}

	/// The loop between the groups is the same as in `testLoopBetweenGroups` but
	/// the results of all result types are tested here.
	@Test
	public void testResultTypes() {
		var eur = Currency.of("EUR");
		eur.referenceCurrency = eur;
		var resource = Flow.elementary("r", mass);
		db.insert(eur, resource);

		var root = processOf("Root");
		var a1 = processOf("#A1");
		var b1 = processOf("#B1");
		for (var p : List.of(root, a1, b1)) {
			var process = db.get(Process.class, p.id);
			var input = process.input(resource, 2);
			input.costs = 3.0;
			input.currency = eur;
			db.update(process);
		}
		link(root, a1, 1);
		link(a1, b1, 1);
		link(b1, a1, 0.5);

		var system = systemOf(root);
		var setup = CalculationSetup.of(system)
			.withImpactMethod(method)
			.withCosts(true);
		var result = new SystemCalculator(db).calculate(setup);
		var groups = AnalysisGroupResult.of(system, result);
		delete(system);
		db.delete(resource, eur);

		for (var flow : result.enviIndex()) {
			var values = groups.getResultsOf(flow);
			double direct = flow.isInput() ? 2 : 1;
			check(values, Map.of(
				"Top", direct,
				"A1", 2 * direct,
				"B1", 2 * direct
			), result.getTotalFlowValueOf(flow));
		}
		assertEquals(2, result.enviIndex().size());

		var costs = groups.getCostResults();
		check(costs, Map.of(
			"Top", 3.0,
			"A1", 6.0,
			"B1", 6.0
		), result.getTotalCosts());

		var addedValue = groups.getAddedValueResults();
		check(addedValue, Map.of(
			"Top", -3.0,
			"A1", -6.0,
			"B1", -6.0
		), -result.getTotalCosts());
	}

	private Process processOf(String name) {
		return processOf(name, 1);
	}

	private Process processOf(String name, double direct) {
		var product = db.insert(Flow.product(name, mass));
		var process = Process.of(name, product);
		process.output(elem, direct);
		return db.insert(process);
	}

	private Process wasteProcessOf(String name) {
		var waste = db.insert(Flow.waste(name, mass));
		var process = Process.of(name, waste);
		process.output(elem, 1);
		return db.insert(process);
	}

	private void link(Process process, Process provider, double amount) {
		link(process, provider.quantitativeReference.flow, amount);
	}

	private void link(Process process, Flow flow, double amount) {
		var p = db.get(Process.class, process.id);
		if (flow.flowType == FlowType.WASTE_FLOW) {
			p.output(flow, amount);
		} else {
			p.input(flow, amount);
		}
		db.update(p);
	}

	private ProductSystem systemOf(Process root) {
		var system = new ProductSystemBuilder(
			db, new LinkingConfig()).build(root);
		var groups = new ArrayList<AnalysisGroup>();
		for (var pid : system.processes) {
			var p = db.get(Process.class, pid);
			var parts = p.name.split("#");
			if (parts.length < 2)
				continue;
			var label = parts[1].strip();
			var group = groups.stream()
					.filter(gi -> gi.name.equals(label))
					.findFirst()
					.orElse(null);
			if (group == null) {
				group = new AnalysisGroup();
				group.name = label;
				groups.add(group);
			}
			group.processes.add(pid);
		}
		system.analysisGroups.addAll(groups);
		return db.insert(system);
	}

	private void delete(ProductSystem system) {
		var deque = new ArrayDeque<RootEntity>();
		for (var pid : system.processes) {
			var p = db.get(Process.class, pid);
			// delete processes before flows
			deque.addFirst(p);
			deque.addLast(p.quantitativeReference.flow);
		}
		db.delete(system);
		for (var e : deque) {
			db.delete(e);
		}
	}

	private Map<String, Double> resultOf(ProductSystem system) {
		var setup = CalculationSetup.of(system)
			.withImpactMethod(method);
		var result = new SystemCalculator(db)
			.calculate(setup);
		var ar = AnalysisGroupResult.of(system, result);
		var impact = Descriptor.of(method.impactCategories.getFirst());
		total = result.getTotalImpactValueOf(impact);
		return ar.getResultsOf(impact);
	}

	private void check(
		Map<String, Double> calculated, Map<String, Double> expected
	) {
		check(calculated, expected, total);
	}

	private void check(
		Map<String, Double> calculated, Map<String, Double> expected, double total
	) {
		assertEquals(expected.keySet(), calculated.keySet());
		for (var key : expected.keySet()) {
			var ve = expected.get(key);
			var vc = calculated.get(key);
			assertNotNull(vc);
			assertEquals(ve, vc, 1e-10);
		}

		var sum = calculated.values().stream()
			.mapToDouble(Double::doubleValue)
			.sum();
		assertEquals("sum of the groups != total result", total, sum, 1e-10);
	}
}
