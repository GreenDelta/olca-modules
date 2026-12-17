package org.openlca.io.olca.migration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import java.util.Arrays;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.openlca.core.database.CategoryDao;
import org.openlca.core.database.IDatabase;
import org.openlca.core.model.Actor;
import org.openlca.core.model.Flow;
import org.openlca.core.model.FlowProperty;
import org.openlca.core.model.ImpactCategory;
import org.openlca.core.model.ImpactMethod;
import org.openlca.core.model.ModelType;
import org.openlca.core.model.ParameterRedef;
import org.openlca.core.model.ParameterRedefSet;
import org.openlca.core.model.Process;
import org.openlca.core.model.ProcessLink;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.model.Project;
import org.openlca.core.model.ProjectVariant;
import org.openlca.core.model.ProviderType;
import org.openlca.core.model.Result;
import org.openlca.core.model.RootEntity;
import org.openlca.core.model.UnitGroup;
import org.openlca.core.model.descriptors.Descriptor;
import org.openlca.io.olca.TestTransferContext;
import org.openlca.io.olca.TransferContext;

public class MigrationExecutorTest {

	private final TestTransferContext c = TestTransferContext.get();
	private final IDatabase source = c.source();
	private final IDatabase target = c.target();

	private Process process;
	private ProductSystem system;

	@Before
	public void setup() {
		// shift the IDs in the target database, so that IDs of the source
		// database are not valid in the target database by accident
		for (int i = 0; i < 100; i++) {
			target.insert(Actor.of("actor " + i));
		}

		var units = UnitGroup.of("Units of mass", "kg");
		var mass = FlowProperty.of("Mass", units);
		var product = Flow.product("product", mass);
		process = Process.of("P", product);
		source.insert(units, mass, product, process);
		system = ProductSystem.of("S", process);
	}

	@After
	public void cleanup() {
		c.clear();
	}

	@Test
	public void createCategoryInTarget() {
		system.category = CategoryDao.sync(
			source, ModelType.PRODUCT_SYSTEM, "Energy", "Electricity by scopes");
		source.insert(system);

		var copy = migrate(system);
		assertNotNull(copy.category);
		assertEquals("Energy/Electricity by scopes", copy.category.toPath());
		assertEquals(ModelType.PRODUCT_SYSTEM, copy.category.modelType);
	}

	@Test
	public void reuseCategoryOfTarget() {
		var existing = CategoryDao.sync(
			target, ModelType.PRODUCT_SYSTEM, "Electricity by scopes");
		system.category = CategoryDao.sync(
			source, ModelType.PRODUCT_SYSTEM, "Electricity by scopes");
		source.insert(system);
		assertNotEquals(existing.id, system.category.id);

		var copy = migrate(system);
		assertEquals(existing, copy.category);
		assertEquals(1, new CategoryDao(target)
			.getRootCategories(ModelType.PRODUCT_SYSTEM).size());
	}

	@Test
	public void migrateWithoutCategory() {
		source.insert(system);
		assertNull(migrate(system).category);
	}

	@Test
	public void mapParameterContexts() {
		var impact = ImpactCategory.of("I", "kg eq.");
		var method = ImpactMethod.of("M");
		method.impactCategories.add(impact);
		source.insert(impact, method);

		system.parameterSets.add(ParameterRedefSet.of("params",
			redef("global", null),
			redef("process", process),
			redef("impact", impact)));
		source.insert(system);

		var copy = migrate(system, method);
		var params = copy.parameterSets.getFirst().parameters;
		assertEquals(3, params.size());
		assertNull(find(params, "global").contextId);

		var p = find(params, "process");
		assertEquals(ModelType.PROCESS, p.contextType);
		assertEquals(copy.referenceProcess.id, p.contextId.longValue());
		assertNotEquals(process.id, p.contextId.longValue());

		var i = find(params, "impact");
		var targetImpact = target.get(ImpactCategory.class, impact.refId);
		assertNotNull(targetImpact);
		assertEquals(ModelType.IMPACT_CATEGORY, i.contextType);
		assertEquals(targetImpact.id, i.contextId.longValue());
		assertNotEquals(impact.id, i.contextId.longValue());

		// the original must not be modified
		var origin = source.get(ProductSystem.class, system.id);
		var originParam = find(
			origin.parameterSets.getFirst().parameters, "process");
		assertEquals(process.id, originParam.contextId.longValue());
	}

	@Test
	public void removeParametersWithUnknownContext() {
		// this process is not part of the system and thus, not migrated
		var other = Process.of("other", process.quantitativeReference.flow);
		source.insert(other);
		system.parameterSets.add(ParameterRedefSet.of("params",
			redef("process", process),
			redef("unknown", other)));
		source.insert(system);

		var params = migrate(system).parameterSets.getFirst().parameters;
		assertEquals(1, params.size());
		assertEquals("process", params.getFirst().name);
	}

	@Test
	public void removeParametersOfProcessMappedToResult() {
		// same product in the target database, but provided by a result
		var ctx = TransferContext.create(source, target);
		var product = ctx.resolve(process.quantitativeReference.flow);
		target.insert(Result.of("R", product));

		var consumerProduct = Flow.product(
			"consumer product", product(process).referenceFlowProperty);
		var consumer = Process.of("consumer", consumerProduct);
		var input = consumer.input(product(process), 1);
		source.insert(consumerProduct, consumer);

		system = ProductSystem.of("S", consumer);
		system.processes.add(process.id);
		var link = new ProcessLink();
		link.processId = consumer.id;
		link.exchangeId = input.id;
		link.flowId = product(process).id;
		link.providerId = process.id;
		system.processLinks.add(link);
		system.parameterSets.add(ParameterRedefSet.of("params",
			redef("consumer", consumer),
			redef("provider", process)));
		source.insert(system);

		var variant = ProjectVariant.of("variant", system);
		variant.parameterRedefs.add(redef("consumer", consumer));
		variant.parameterRedefs.add(redef("provider", process));
		var project = Project.of("project");
		project.variants.add(variant);
		source.insert(project);

		var copy = migrate(MatchingStrategy.ANY, project);
		assertEquals(ProviderType.RESULT,
			copy.processLinks.getFirst().providerType);
		var params = copy.parameterSets.getFirst().parameters;
		assertEquals(1, params.size());
		assertEquals("consumer", params.getFirst().name);

		var projectCopy = target.get(Project.class, project.refId);
		var redefs = projectCopy.variants.getFirst().parameterRedefs;
		assertEquals(1, redefs.size());
		assertEquals("consumer", redefs.getFirst().name);
		assertEquals(copy.referenceProcess.id,
			redefs.getFirst().contextId.longValue());
	}

	private Flow product(Process p) {
		return p.quantitativeReference.flow;
	}

	private ProductSystem migrate(RootEntity... entities) {
		return migrate(MatchingStrategy.BY_ID, entities);
	}

	private ProductSystem migrate(
		MatchingStrategy strategy, RootEntity... entities
	) {
		var descriptors = Arrays.stream(entities)
			.map(Descriptor::of)
			.toList();
		var config = new MigrationConfig(
			source, target, descriptors, false,
			new MatchingStrategy[]{strategy});
		var plan = MigrationPlan.createFrom(config);
		assertFalse(plan.isError());
		var res = MigrationExecutor.of(plan.value(), config).execute();
		assertFalse(res.isError());
		var systems = target.getAll(ProductSystem.class);
		assertEquals(1, systems.size());
		return systems.getFirst();
	}

	private ParameterRedef redef(String name, RootEntity context) {
		var redef = ParameterRedef.of(name);
		if (context != null) {
			redef.contextId = context.id;
			redef.contextType = ModelType.of(context);
		}
		return redef;
	}

	private ParameterRedef find(List<ParameterRedef> params, String name) {
		return params.stream()
			.filter(p -> name.equals(p.name))
			.findFirst()
			.orElseThrow();
	}
}
