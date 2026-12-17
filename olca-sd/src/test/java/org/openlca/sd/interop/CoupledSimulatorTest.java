package org.openlca.sd.interop;

import static org.junit.Assert.*;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.openlca.commons.Res;
import org.openlca.core.database.Derby;
import org.openlca.core.database.IDatabase;
import org.openlca.core.math.SystemCalculator;
import org.openlca.core.matrix.solvers.JavaSolver;
import org.openlca.core.model.Currency;
import org.openlca.core.model.Flow;
import org.openlca.core.model.FlowProperty;
import org.openlca.core.model.ImpactCategory;
import org.openlca.core.model.ImpactMethod;
import org.openlca.core.model.ModelType;
import org.openlca.core.model.Parameter;
import org.openlca.core.model.ParameterRedef;
import org.openlca.core.model.ParameterRedefSet;
import org.openlca.core.model.Process;
import org.openlca.core.model.ProcessLink;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.model.ProviderType;
import org.openlca.core.model.RootEntity;
import org.openlca.core.model.UnitGroup;
import org.openlca.sd.model.Auxil;
import org.openlca.sd.model.EntityRef;
import org.openlca.sd.model.Id;
import org.openlca.sd.model.SdModel;
import org.openlca.sd.model.SimSpecs;
import org.openlca.sd.model.SystemBinding;
import org.openlca.sd.model.VarBinding;
import org.openlca.sd.model.cells.Cell;

/// Tests how parameters are applied in the calculations. The process emits `e`
/// (= 1) units of a flow. The factors of this flow are the local parameter `k`
/// (= 10) in the `local` impact category and the global parameter `k` (= 5) in
/// the `global` category. There are two variables in the model:
/// `a = 100, 200, 300` and `b = 1, 2, 3`.
public class CoupledSimulatorTest {

	private IDatabase db;
	private FlowProperty mass;
	private Process process;
	private ImpactCategory local;
	private ImpactCategory global;
	private ImpactCategory unused;
	private ProductSystem system;
	private SdModel model;

	@Before
	public void setup() {
		db = Derby.createInMemory();
		var units = db.insert(UnitGroup.of("Mass units", "kg"));
		mass = db.insert(FlowProperty.of("Mass", units));
		var product = db.insert(Flow.product("product", mass));
		var emission = db.insert(Flow.elementary("emission", mass));
		db.insert(Parameter.global("k", 5));

		var p = Process.of("process", product);
		p.parameters.add(Parameter.process("e", 1));
		p.output(emission, 1).formula = "e";
		process = db.insert(p);

		local = categoryOf("local", emission, 10.0);
		global = categoryOf("global", emission, null);
		unused = categoryOf("unused", emission, 1.0);
		var method = ImpactMethod.of("method");
		method.impactCategories.add(local);
		method.impactCategories.add(global);
		method = db.insert(method);
		system = db.insert(ProductSystem.of(process));

		model = new SdModel();
		model.setId("model");
		model.setName("model");
		var specs = new SimSpecs();
		specs.setStart(1);
		specs.setEnd(3);
		specs.setDt(1);
		model.setSimSpecs(specs);
		model.vars().add(new Auxil(Id.of("a"), Cell.of("100 * time")));
		model.vars().add(new Auxil(Id.of("b"), Cell.of("time")));
		model.lca().impactMethod(EntityRef.of(method));
	}

	@After
	public void tearDown() throws Exception {
		db.close();
	}

	@Test
	public void testNoBindings() {
		add(system);
		check(local, 10, 10, 10);
		check(global, 5, 5, 5);
	}

	@Test
	public void testImpactParameter() {
		add(system);
		bind("a", "k", local);
		for (var regionalized : new boolean[]{true, false}) {
			model.lca().withRegionalization(regionalized);
			check(local, 100, 200, 300);
			check(global, 5, 5, 5);
		}
	}

	@Test
	public void testOverwriteGlobalParameter() {
		bind("a", "k", null);
		add(system);
		check(global, 100, 200, 300);
		check(local, 10, 10, 10);

		// it is only overwritten in the second system
		add(system).varBindings().add(new VarBinding(Id.of("b"), "K", null));
		check(global, 101, 202, 303);
		check(local, 20, 20, 20);
	}

	@Test
	public void testBaselineParameters() {
		var baseline = ParameterRedefSet.of("baseline",
			redefOf("e", 2, process), redefOf("k", 7, null),
			// this should not be applied on the global parameter
			redefOf("k", 42, unused));
		baseline.isBaseline = true;
		system.parameterSets.add(ParameterRedefSet.of("other",
			redefOf("e", 1000, process)));
		system.parameterSets.add(baseline);
		system = db.update(system);

		var binding = add(system);
		check(local, 20, 20, 20);
		check(global, 14, 14, 14);

		bind("a", "k", null);
		check(global, 200, 400, 600);

		binding.varBindings().add(
			new VarBinding(Id.of("b"), "e", EntityRef.of(process)));
		check(global, 100, 400, 900);
		check(local, 10, 20, 30);
	}

	/// A binding that cannot be applied should not change another parameter with
	/// the same name.
	@Test
	public void testSkipInvalidBindings() {
		var other = db.insert(
			Process.of("other", db.insert(Flow.product("other", mass))));
		bind("a", "k", unused);
		bind("a", "unknown", null);
		bind("a", "unknown", local);
		model.lca().paramBindings().add(new VarBinding(Id.of("a"), "k",
			new EntityRef("deleted", "deleted", ModelType.IMPACT_CATEGORY)));
		var binding = add(system);
		binding.varBindings().add(
			new VarBinding(Id.of("a"), "k", EntityRef.of(other)));
		binding.varBindings().add(
			new VarBinding(Id.of("a"), "k", EntityRef.of(process)));

		check(local, 10, 10, 10);
		check(global, 5, 5, 5);
	}

	@Test
	public void testSubSystem() {
		// the sub-system has an own parameter set
		var baseline = ParameterRedefSet.of("baseline", redefOf("k", 7, null));
		baseline.isBaseline = true;
		system.parameterSets.add(baseline);
		system = db.update(system);

		var product = process.quantitativeReference.flow;
		var top = Process.of("top", db.insert(Flow.product("top", mass)));
		top.input(product, 1);
		top = db.insert(top);
		var input = top.exchanges.stream()
			.filter(e -> e.isInput)
			.findFirst()
			.orElseThrow();

		var topSystem = ProductSystem.of(top);
		topSystem.processes.add(system.id);
		var link = new ProcessLink();
		link.providerId = system.id;
		link.providerType = ProviderType.SUB_SYSTEM;
		link.flowId = product.id;
		link.processId = top.id;
		link.exchangeId = input.id;
		topSystem.processLinks.add(link);
		topSystem = db.insert(topSystem);

		var binding = add(topSystem);
		check(local, 10, 10, 10);

		bind("a", "k", null);
		bind("a", "k", local);
		check(global, 100, 200, 300);
		check(local, 100, 200, 300);

		binding.varBindings().add(new VarBinding(Id.of("b"), "k", null));
		check(global, 1, 2, 3);
		check(local, 100, 200, 300);
	}

	@Test
	public void testMissingVariable() {
		add(system);
		bind("missing", "k", local);
		assertTrue(run().isError());
	}

	/// Without impact categories and costs, the systems are not loaded and
	/// calculated, so that invalid systems and bindings do not matter.
	@Test
	public void testSkipUnusedSystems() {
		model.lca().systemBindings().add(new SystemBinding(
			new EntityRef("deleted", "deleted", ModelType.PRODUCT_SYSTEM)));
		add(system).setAmountVar(Id.of("missing"));
		var empty = db.insert(ImpactMethod.of("empty"));

		for (var method : new EntityRef[]{null, EntityRef.of(empty)}) {
			model.lca().impactMethod(method);
			var result = run().orElseThrow();
			assertArrayEquals(
				new double[]{1, 2, 3}, result.timeLine(), 1e-10);
			assertEquals(2, result.vars().size());
			assertFalse(result.hasImpactResults());
			assertFalse(result.hasCosts());
		}

		model.lca().withCosts(true);
		var calculator = new SystemCalculator(db).withSolver(new JavaSolver());
		assertTrue(CoupledSimulator.of(model, db, calculator).isError());
	}

	@Test
	public void testCostsWithoutMethod() {
		var currency = Currency.of("EUR");
		currency.referenceCurrency = currency;
		currency.conversionFactor = 1;
		currency = db.insert(currency);
		var input = process.input(
			db.insert(Flow.elementary("resource", mass)), 1);
		input.costs = 2.0;
		input.currency = currency;
		process = db.update(process);

		add(system).setAmountVar(Id.of("b"));
		model.lca().impactMethod(null);
		model.lca().withCosts(true);
		var result = run().orElseThrow();
		assertFalse(result.hasImpactResults());
		assertArrayEquals(
			new double[]{2, 4, 6}, result.costResults(), 1e-10);
	}

	private ImpactCategory categoryOf(String name, Flow flow, Double k) {
		var impact = ImpactCategory.of(name, "points");
		if (k != null) {
			impact.parameters.add(Parameter.impact("k", k));
		}
		impact.factor(flow, 1).formula = "k";
		return db.insert(impact);
	}

	private ParameterRedef redefOf(
		String name, double value, RootEntity context
	) {
		var redef = new ParameterRedef();
		redef.name = name;
		redef.value = value;
		if (context != null) {
			redef.contextId = context.id;
			redef.contextType = ModelType.of(context);
		}
		return redef;
	}

	private SystemBinding add(ProductSystem system) {
		var binding = new SystemBinding(EntityRef.of(system));
		model.lca().systemBindings().add(binding);
		return binding;
	}

	private void bind(String variable, String param, ImpactCategory context) {
		var ref = context != null ? EntityRef.of(context) : null;
		model.lca().paramBindings().add(
			new VarBinding(Id.of(variable), param, ref));
	}

	private void check(ImpactCategory impact, double... expected) {
		var result = run().orElseThrow();
		var indicator = result.getImpactCategories()
			.stream()
			.filter(d -> d.id == impact.id)
			.findFirst()
			.orElseThrow();
		assertArrayEquals(
			expected, result.impactResultsOf(indicator), 1e-10);
	}

	private Res<CoupledResult> run() {
		// the calculator caches database contents
		var calculator = new SystemCalculator(db).withSolver(new JavaSolver());
		var simulator = CoupledSimulator.of(model, db, calculator).orElseThrow();
		simulator.run(new Progress() {
			@Override
			public void tick() {
			}

			@Override
			public boolean isCanceled() {
				return false;
			}
		});
		return simulator.getResult();
	}
}
