package org.openlca.core.services;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.Test;
import org.openlca.core.Tests;
import org.openlca.core.database.IDatabase;
import org.openlca.core.database.NativeSql;
import org.openlca.jsonld.Json;

import com.google.gson.JsonObject;

/// Data sets with the same category path that are put via the data service
/// (which is used by the IPC and MCP servers) should all end up in the same
/// category and should not create duplicate categories.
public class ParallelCategoryPutTest {

	private final IDatabase db = Tests.getDb();
	private final JsonDataService service = new JsonDataService(db);

	@Test
	public void testSequentialPuts() {
		var root = uniqueRoot();
		var path = root + "/Sub/Leaf";
		for (int i = 0; i < 5; i++) {
			for (var type : new String[]{"Process", "Flow", "Actor"}) {
				assertTrue(put(type, type + " " + i, path));
			}
		}
		// one category tree for each model type
		assertEquals(3, countBelow(root, root));
		assertEquals(3, countBelow(root, "Sub"));
		assertEquals(3, countBelow(root, "Leaf"));
	}

	@Test
	public void testConcurrentPuts() throws Exception {
		var root = uniqueRoot();
		var path = root + "/Sub/Leaf";
		var pool = Executors.newFixedThreadPool(8);
		try {
			var futures = new ArrayList<Future<Boolean>>();
			for (int i = 0; i < 32; i++) {
				var name = "Process " + i;
				futures.add(pool.submit(() -> put("Process", name, path)));
			}
			for (var f : futures) {
				assertTrue(f.get());
			}
		} finally {
			pool.shutdown();
		}
		assertEquals(1, countBelow(root, root));
		assertEquals(1, countBelow(root, "Sub"));
		assertEquals(1, countBelow(root, "Leaf"));
	}

	private String uniqueRoot() {
		return "root_" + UUID.randomUUID().toString().substring(0, 8);
	}

	private boolean put(String type, String name, String category) {
		var json = new JsonObject();
		Json.put(json, "@type", type);
		Json.put(json, "name", name);
		Json.put(json, "category", category);
		return service.put(json).isValue();
	}

	/// Counts the categories with the given name in the trees that start
	/// with a root category with the given root name.
	private int countBelow(String root, String name) {
		var parents = new HashMap<Long, Long>();
		var names = new HashMap<Long, String>();
		var sql = "select id, name, f_category from tbl_categories";
		NativeSql.on(db).query(sql, r -> {
			long id = r.getLong(1);
			names.put(id, r.getString(2));
			long parent = r.getLong(3);
			if (!r.wasNull()) {
				parents.put(id, parent);
			}
			return true;
		});
		int count = 0;
		for (var e : names.entrySet()) {
			if (!name.equals(e.getValue()))
				continue;
			long id = e.getKey();
			while (parents.containsKey(id)) {
				id = parents.get(id);
			}
			if (root.equals(names.get(id))) {
				count++;
			}
		}
		return count;
	}
}
