package org.openlca.ipc;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;

import org.openlca.core.services.ServerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/// Serves the JSON-RPC protocol of the IPC server over HTTP. The servlet can
/// be used standalone in the [Server] or mounted into another Jetty server.
public class IpcServlet extends HttpServlet {

	private final transient Logger log = LoggerFactory.getLogger(getClass());
	private final transient RpcDispatcher dispatcher;
	private final transient ServerConfig config;
	private final transient Semaphore permits;
	private final transient Gson gson = new Gson();

	public IpcServlet(RpcDispatcher dispatcher, ServerConfig config) {
		this.dispatcher = dispatcher;
		this.config = config;

		// TODO: currently it uses the max. thread count from the config to limit
		// the number of possible parallel requests, but we may need to rethink
		// this. also, the thread count is used in the internal calculation queue of
		// the server
		this.permits = new Semaphore(Math.max(config.threadCount(), 1), true);
	}

	@Override
	protected void service(
		HttpServletRequest req, HttpServletResponse resp
	) throws IOException {

		var error = RequestCheck.errorOf(req, config.allowBrowser());
		if (error != null) {
			log.warn("rejected IPC request: {}", error);
			resp.setStatus(403);
			write(resp, Responses.error(403, error, null));
			return;
		}

		addCorsHeaders(req, resp);
		if ("OPTIONS".equals(req.getMethod())) {
			// the preflight request of a browser for a cross-origin request
			resp.setStatus(204);
			return;
		}
		if (!"POST".equals(req.getMethod())) {
			write(resp, Responses.requestError("only HTTP POST is allowed"));
			return;
		}

		// read the request
		RpcRequest rpc;
		try (var reader = new InputStreamReader(
			req.getInputStream(), StandardCharsets.UTF_8)) {
			rpc = gson.fromJson(reader, RpcRequest.class);
		} catch (Exception e) {
			write(resp, Responses.requestError(
				"failed to parse request body: " + e.getMessage()));
			return;
		}

		// queue the request
		try {
			permits.acquire();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			write(resp, Responses.serverError(e, rpc));
			return;
		}

		// execute the request and serve the response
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
		write(resp, response);
	}

	/// Adds the CORS headers for an allowed request of a web page from another
	/// origin. A browser only passes the response to that page if these
	/// headers are present.
	private void addCorsHeaders(
		HttpServletRequest req, HttpServletResponse resp
	) {
		if (!config.allowBrowser() || req.getHeader("Origin") == null)
			return;
		resp.setHeader("Access-Control-Allow-Origin", "*");
		resp.setHeader("Access-Control-Allow-Methods", "POST, OPTIONS");
		resp.setHeader("Access-Control-Allow-Headers", "Content-Type");
	}

	private void write(
		HttpServletResponse resp, RpcResponse r
	) throws IOException {
		resp.setHeader("Content-Type", "application/json");
		var json = gson.toJson(r).getBytes(StandardCharsets.UTF_8);
		resp.setContentLength(json.length);
		try (var out = resp.getOutputStream()) {
			out.write(json);
		}
	}
}
