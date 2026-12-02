package org.openlca.ipc;

import org.openlca.core.services.Response;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/// Utility methods for creating RPC responses. The error codes are either the
/// codes of the JSON-RPC specification (e.g. `-32601` for an unknown method)
/// or HTTP status codes (e.g. `404` when something was not found).
public class Responses {

	private Responses() {
	}

	/// Returns the string `ok` as result.
	public static RpcResponse ok(RpcRequest req) {
		return ok(new JsonPrimitive("ok"), req);
	}

	public static RpcResponse ok(String message, RpcRequest req) {
		var m = message != null ? message : "";
		return ok(new JsonPrimitive(m), req);
	}

	public static RpcResponse ok(JsonElement result, RpcRequest req) {
		var response = new RpcResponse();
		if (req != null) {
			response.id = req.id;
		}
		response.result = result;
		return response;
	}

	/// Converts a response of the openLCA services into an RPC response: an
	/// empty response is converted into a `404` error.
	public static RpcResponse of(
		Response<? extends JsonElement> r, RpcRequest req
	) {
		if (r == null)
			return internalServerError("failed to produced response", req);
		if (r.isValue())
			return ok(r.value(), req);
		if (r.isEmpty())
			return notFound("resource not found", req);
		if (r.isError())
			return internalServerError(r.error(), req);
		return internalServerError("invalid response state", req);
	}

	public static RpcResponse badRequest(String message, RpcRequest req) {
		return error(400, message, req);
	}

	public static RpcResponse notFound(String message, RpcRequest req) {
		return error(404, message, req);
	}

	public static RpcResponse internalServerError(
		String message, RpcRequest req
	) {
		return error(500, message, req);
	}

	public static RpcResponse error(int code, String message, RpcRequest req) {
		var error = new RpcError();
		error.code = code;
		error.message = message;
		return response(error, req);
	}

	/// An unexpected error of the server (JSON-RPC code `-32000`).
	public static RpcResponse serverError(Exception e, RpcRequest req) {
		return error(-32000, "Unhandled server error: " + e.getMessage(), req);
	}

	/// The request is not a valid JSON-RPC request (JSON-RPC code `-32600`);
	/// as the request could not be read, the response has no ID.
	public static RpcResponse requestError(String message) {
		return error(-32600,
			"The JSON sent is not a valid Request object: " + message, null);
	}

	/// The requested method does not exist (JSON-RPC code `-32601`).
	public static RpcResponse unknownMethod(RpcRequest req) {
		var method = req == null ? "?" : req.method;
		return error(-32601, "Does not understand: " + method, req);
	}

	/// The parameters of the request are invalid (JSON-RPC code `-32602`).
	public static RpcResponse invalidParams(String message, RpcRequest req) {
		return error(-32602, "Invalid parameters: " + message, req);
	}

	private static RpcResponse response(RpcError error, RpcRequest req) {
		var response = new RpcResponse();
		response.error = error;
		if (req != null) {
			response.id = req.id;
		}
		return response;
	}
}
