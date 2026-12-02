package org.openlca.ipc.handlers;

import org.openlca.core.database.IDatabase;
import org.openlca.core.services.DataSync;
import org.openlca.core.services.JsonResultService;
import org.openlca.core.services.ServerConfig;
import org.openlca.ipc.Server;

/// The shared context of the IPC handlers.
///
/// @param server  the server in which the handlers are registered
/// @param config  the configuration of the server
/// @param results the calculation results of the server
/// @param sync    synchronizes data changes with the environment of the
///                server, e.g. the openLCA application; [DataSync#NONE] if
///                `null`
public record HandlerContext(
	Server server, ServerConfig config, JsonResultService results,
	DataSync sync) {

	public HandlerContext {
		sync = sync != null ? sync : DataSync.NONE;
	}

	public IDatabase db() {
		return config.db();
	}
}
