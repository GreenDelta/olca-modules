package org.openlca.ipc;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/// Serves the JSON-RPC protocol of the IPC server over HTTP. The servlet can
/// be used standalone in the [Server] or mounted into another Jetty server.
///
/// Requests are handled with the same rules as before the switch to Jetty:
/// only `POST` requests are accepted on any path, responses are always sent
/// with status 200 (errors are JSON-RPC error objects), and cross-origin
/// requests from any origin are allowed.
public class IpcServlet extends HttpServlet {

	private final transient Logger log = LoggerFactory.getLogger(getClass());
	private final transient RpcDispatcher dispatcher;
	private final transient Semaphore permits;
	private final transient Gson gson = new Gson();

	/// Creates a new servlet.
	///
	/// @param dispatcher    the dispatcher of the RPC methods
	/// @param maxConcurrent the maximum number of requests that are processed
	///                      at the same time; further requests wait until a
	///                      running request is finished
	public IpcServlet(RpcDispatcher dispatcher, int maxConcurrent) {
		this.dispatcher = dispatcher;
		this.permits = new Semaphore(Math.max(maxConcurrent, 1), true);
	}

	@Override
	protected void service(HttpServletRequest req, HttpServletResponse resp)
		throws IOException {
		if (!"POST".equals(req.getMethod())) {
			serve(resp, Responses.requestError("only HTTP POST is allowed"));
			return;
		}

		RpcRequest rpc;
		try (var reader = new InputStreamReader(
			req.getInputStream(), StandardCharsets.UTF_8)) {
			rpc = gson.fromJson(reader, RpcRequest.class);
		} catch (Exception e) {
			serve(resp, Responses.requestError(
				"failed to parse request body: " + e.getMessage()));
			return;
		}

		try {
			permits.acquire();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			serve(resp, Responses.serverError(e, rpc));
			return;
		}
		RpcResponse response;
		try {
			if (rpc != null) {
				log.trace("handle request {}/{}", rpc.id, rpc.method);
			}
			response = dispatcher.dispatch(rpc);
		} catch (Exception e) {
			response = Responses.serverError(e, rpc);
		} finally {
			permits.release();
		}
		serve(resp, response);
	}

	private void serve(HttpServletResponse resp, RpcResponse r)
		throws IOException {
		resp.setStatus(200);
		resp.setHeader("Content-Type", "application/json");
		resp.setHeader("Access-Control-Allow-Origin", "*");
		resp.setHeader("Access-Control-Allow-Methods", "POST");
		resp.setHeader("Access-Control-Allow-Headers",
			"Content-Type, Allow-Control-Allow-Headers");
		var json = gson.toJson(r).getBytes(StandardCharsets.UTF_8);
		resp.setContentLength(json.length);
		try (var out = resp.getOutputStream()) {
			out.write(json);
		}
	}
}
