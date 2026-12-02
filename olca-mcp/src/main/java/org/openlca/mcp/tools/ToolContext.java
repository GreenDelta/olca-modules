package org.openlca.mcp.tools;

import org.openlca.core.database.IDatabase;
import org.openlca.core.services.DataSync;
import org.openlca.core.services.JsonDataService;

/// The shared context of the tools: the database, the JSON-LD data service of
/// that database, the synchronization of data changes, and the store of the
/// calculation results.
///
/// @param db      the database of the server
/// @param data    the JSON-LD data service, the same as used by the IPC server
/// @param sync    the synchronization of data changes, e.g. with the UI
/// @param results the calculation results of the server
public record ToolContext(
	IDatabase db, JsonDataService data, DataSync sync, ResultStore results) {

	public static ToolContext of(IDatabase db, DataSync sync) {
		return of(db, sync, new ResultStore(db, null));
	}

	public static ToolContext of(
		IDatabase db, DataSync sync, ResultStore results
	) {
		return new ToolContext(
			db,
			new JsonDataService(db),
			sync != null ? sync : DataSync.NONE,
			results != null ? results : new ResultStore(db, null));
	}
}
