package org.openlca.ipc.handlers;

import org.openlca.core.database.IDatabase;
import org.openlca.core.services.JsonResultService;
import org.openlca.core.services.ServerConfig;
import org.openlca.ipc.Server;

/// The shared context of the IPC handlers.
///
/// @param server  the server in which the handlers are registered
/// @param config  the configuration of the server
/// @param results the calculation results of the server
public record HandlerContext(
	Server server, ServerConfig config, JsonResultService results) {

	public IDatabase db() {
		return config.db();
	}
}
