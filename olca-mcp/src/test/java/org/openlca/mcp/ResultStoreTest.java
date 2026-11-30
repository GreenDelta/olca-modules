package org.openlca.mcp;

import static org.junit.Assert.*;

import java.time.Duration;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.openlca.core.database.Derby;
import org.openlca.core.database.IDatabase;
import org.openlca.core.model.CalculationSetup;
import org.openlca.core.services.Response;
import org.openlca.core.services.ResultState;
import org.openlca.mcp.tools.ResultStore;

public class ResultStoreTest {

	private static IDatabase db;
	private static TestModel model;

	@BeforeClass
	public static void setup() {
		db = Derby.createInMemory();
		model = TestModel.create(db);
	}

	@AfterClass
	public static void tearDown() throws Exception {
		db.close();
	}

	private CalculationSetup calcSetup() {
		return CalculationSetup.of(model.system())
			.withImpactMethod(model.method());
	}

	@Test
	public void testCalculate() {
		try (var store = new ResultStore(db, null)) {
			var info = store.calculate(calcSetup());
			var state = store.await(info.id(), Duration.ofSeconds(30), null);
			assertTrue("state: " + state, state instanceof ResultState.Ready);
			var r = store.withResult(info.id(), result -> Response.of(
				result.getTotalImpacts().getFirst().value()));
			assertEquals(2.125, r.value(), 1e-10);
		}
	}

	@Test
	public void testLeastRecentlyUsedIsDisposed() {
		try (var store = new ResultStore(db, null, 2, Duration.ofMinutes(5))) {
			var first = store.calculate(calcSetup());
			var second = store.calculate(calcSetup());
			store.touch(first.id()); // second is now the least recently used
			var third = store.calculate(calcSetup());
			var ids = store.list().stream().map(ResultStore.Info::id).toList();
			assertEquals(2, ids.size());
			assertTrue(ids.contains(first.id()));
			assertTrue(ids.contains(third.id()));
			assertTrue(store.state(second.id()) instanceof ResultState.Empty);
		}
	}

	@Test
	public void testIdleResultsAreDisposed() throws Exception {
		try (var store = new ResultStore(db, null, 5, Duration.ofMillis(200))) {
			var info = store.calculate(calcSetup());
			store.await(info.id(), Duration.ofSeconds(30), null);
			// the sweeper runs every second at most; we wait a bit longer
			for (int i = 0; i < 40 && !store.list().isEmpty(); i++) {
				Thread.sleep(100);
			}
			assertTrue(store.list().isEmpty());
			assertTrue(store.state(info.id()) instanceof ResultState.Empty);
		}
	}

	@Test
	public void testCloseDisposesAll() {
		var store = new ResultStore(db, null);
		var info = store.calculate(calcSetup());
		store.await(info.id(), Duration.ofSeconds(30), null);
		store.close();
		assertTrue(store.list().isEmpty());
		assertThrows(IllegalStateException.class, () -> store.calculate(calcSetup()));
	}
}
