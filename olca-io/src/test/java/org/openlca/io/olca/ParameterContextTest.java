package org.openlca.io.olca;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.openlca.core.database.IDatabase;
import org.openlca.core.io.ImportLog.State;
import org.openlca.core.model.Actor;
import org.openlca.core.model.Flow;
import org.openlca.core.model.FlowProperty;
import org.openlca.core.model.ImpactCategory;
import org.openlca.core.model.ModelType;
import org.openlca.core.model.ParameterRedef;
import org.openlca.core.model.ParameterRedefSet;
import org.openlca.core.model.Process;
import org.openlca.core.model.ProductSystem;
import org.openlca.core.model.Project;
import org.openlca.core.model.ProjectVariant;
import org.openlca.core.model.RootEntity;
import org.openlca.core.model.UnitGroup;

/// Tests that the contexts of parameter redefinitions in product systems and
/// projects are correctly mapped when they are copied to another database.
public class ParameterContextTest {

	private final TestTransferContext c = TestTransferContext.get();
	private final IDatabase source = c.source();
	private final IDatabase target = c.target();

	private Process process;
	private ImpactCategory impact;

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
		impact = ImpactCategory.of("I", "kg eq.");
		source.insert(units, mass, product, process, impact);
	}

	@After
	public void cleanup() {
		c.clear();
	}

	@Test
	public void mapContextsInDatabaseImport() {
		var system = createSystem();
		var project = createProject(system);

		var dbImport = new DatabaseImport(source, target);
		dbImport.run();

		var systemCopy = target.get(ProductSystem.class, system.refId);
		checkMapped(systemCopy.parameterSets.getFirst().parameters);
		var projectCopy = target.get(Project.class, project.refId);
		checkMapped(projectCopy.variants.getFirst().parameterRedefs);
		assertFalse(dbImport.log().messagesOf(State.WARNING).stream()
			.anyMatch(m -> m.message().contains("removed redefinition")));
	}

	@Test
	public void removeUnknownContextsInSystem() {
		var system = createSystem();
		// the impact category is not transferred here
		var ctx = TransferContext.create(source, target);
		var copy = ctx.resolve(system);
		checkImpactRemoved(ctx, copy.parameterSets.getFirst().parameters);
	}

	@Test
	public void removeUnknownContextsInProject() {
		var project = createProject(ProductSystem.of("S", process));
		var ctx = TransferContext.create(source, target);
		var copy = ctx.resolve(project);
		checkImpactRemoved(ctx, copy.variants.getFirst().parameterRedefs);
	}

	private ProductSystem createSystem() {
		var system = ProductSystem.of("S", process);
		system.parameterSets.add(ParameterRedefSet.of("params",
			redef("global", null),
			redef("process", process),
			redef("impact", impact)));
		return source.insert(system);
	}

	private Project createProject(ProductSystem system) {
		if (system.id == 0) {
			source.insert(system);
		}
		var project = Project.of("project");
		var variant = ProjectVariant.of("variant", system);
		variant.parameterRedefs.addAll(List.of(
			redef("global", null),
			redef("process", process),
			redef("impact", impact)));
		project.variants.add(variant);
		return source.insert(project);
	}

	private void checkMapped(List<ParameterRedef> params) {
		assertEquals(3, params.size());
		assertNull(find(params, "global").contextId);
		checkContext(find(params, "process"), process);
		checkContext(find(params, "impact"), impact);
	}

	private void checkImpactRemoved(
		TransferContext ctx, List<ParameterRedef> params
	) {
		assertEquals(2, params.size());
		assertNull(find(params, "global").contextId);
		checkContext(find(params, "process"), process);
		assertTrue(ctx.log().messagesOf(State.WARNING).stream()
			.anyMatch(m -> m.message().contains("'impact'")));
	}

	private void checkContext(ParameterRedef redef, RootEntity origin) {
		var copy = target.get(origin.getClass(), origin.refId);
		assertEquals(ModelType.of(origin), redef.contextType);
		assertEquals(copy.id, redef.contextId.longValue());
		assertNotEquals(origin.id, redef.contextId.longValue());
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
