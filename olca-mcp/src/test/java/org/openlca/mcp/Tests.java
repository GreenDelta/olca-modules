package org.openlca.mcp;

import org.openlca.core.database.Derby;
import org.openlca.core.database.IDatabase;

/// Shared resources of the tests: creating a database takes some time, so the
/// tests use the same in-memory database with the same [TestModel]; tests that
/// add other data should delete it afterwards.
class Tests {

	private static IDatabase db;
	private static TestModel model;

	static synchronized IDatabase getDb() {
		if (db == null) {
			db = Derby.createInMemory();
		}
		return db;
	}

	static synchronized TestModel getModel() {
		if (model == null) {
			model = TestModel.create(getDb());
		}
		return model;
	}
}
