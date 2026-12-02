package org.openlca.ipc.handlers;

import org.openlca.ipc.Responses;
import org.openlca.ipc.Rpc;
import org.openlca.ipc.RpcRequest;
import org.openlca.ipc.RpcResponse;
import org.openlca.ipc.Server;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;

public class RuntimeHandler {

	private final HandlerContext context;

	public RuntimeHandler(HandlerContext context) {
		this.context = context;
	}

	/// Returns the name and the API version of the server, e.g.
	/// `{"name": "openLCA IPC", "version": "2.1.0"}`.
	@Rpc("runtime/version")
	public RpcResponse version(RpcRequest req) {
		var obj = new JsonObject();
		obj.addProperty("name", "openLCA IPC");
		obj.addProperty("version", Server.API_VERSION);
		return Responses.ok(obj, req);
	}

	@Rpc(value = "runtime/shutdown", writes = true)
	public RpcResponse shutdown(RpcRequest req) {
		Logger log = LoggerFactory.getLogger(getClass());
		log.info("Shutdown server and close database");
		try {
			context.server().stop();
			context.db().close();
			return Responses.ok(req);
		} catch (Exception e) {
			return Responses.serverError(e, req);
		}
	}
}
