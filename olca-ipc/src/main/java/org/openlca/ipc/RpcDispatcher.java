package org.openlca.ipc;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.openlca.commons.Strings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Dispatches JSON-RPC requests to the `@Rpc` annotated methods of registered
/// handlers. The dispatcher is independent of the HTTP layer, so that the same
/// methods can be served by the standalone [Server] or by an [IpcServlet] that
/// is mounted into another server (e.g. together with the MCP server).
public class RpcDispatcher {

	private final Logger log = LoggerFactory.getLogger(getClass());
	private final ConcurrentHashMap<String, Handler> handlers =
		new ConcurrentHashMap<>();
	private final boolean readOnly;
	private final List<Consumer<RpcCallEvent>> listeners =
		new CopyOnWriteArrayList<>();

	public RpcDispatcher() {
		this(false);
	}

	/// Creates a new dispatcher. In read-only mode, methods that change
	/// something (see [Rpc#writes()]) are rejected.
	public RpcDispatcher(boolean readOnly) {
		this.readOnly = readOnly;
	}

	/// Registers the `@Rpc` annotated methods of the given handler as request
	/// handlers. A method must take an [RpcRequest] as its only parameter and
	/// return an [RpcResponse]. Methods with an already registered name are
	/// ignored.
	public void register(Object handler) {
		if (handler == null)
			return;
		log.info("Register @Rpc methods from instance of {}", handler.getClass());
		try {
			var error = "Cannot register method for {}: it must take an "
				+ "RpcRequest parameter and return an RpcResponse";
			for (var method : handler.getClass().getMethods()) {
				if (!method.isAnnotationPresent(Rpc.class))
					continue;
				var rpc = method.getAnnotation(Rpc.class);
				var methodId = rpc.value();
				if (handlers.containsKey(methodId)) {
					log.error("A handler for '{}' is already registered", methodId);
					continue;
				}

				if (method.getParameterCount() != 1
					|| method.getParameterTypes()[0] != RpcRequest.class
					|| method.getReturnType() != RpcResponse.class) {
					log.error(error, methodId);
					continue;
				}

				handlers.put(methodId, new Handler(handler, method, rpc.writes()));
				log.info("Registered method {}", methodId);
			}
		} catch (Exception e) {
			log.error("Failed to register handlers", e);
		}
	}

	/// Calls the handler of the given request and returns its response. Never
	/// returns `null`; errors are returned as error responses. The listeners
	/// are notified about each call.
	public RpcResponse dispatch(RpcRequest req) {
		if (req == null)
			return Responses.requestError("empty request");
		long start = System.currentTimeMillis();
		var resp = call(req);
		var event = new RpcCallEvent(Instant.ofEpochMilli(start), req.method,
			resp.error != null, System.currentTimeMillis() - start);
		for (var listener : listeners) {
			try {
				listener.accept(event);
			} catch (Exception e) {
				log.error("IPC call listener failed", e);
			}
		}
		return resp;
	}

	private RpcResponse call(RpcRequest req) {
		if (Strings.isBlank(req.method))
			return Responses.unknownMethod(req);
		var handler = handlers.get(req.method);
		if (handler == null)
			return Responses.unknownMethod(req);
		if (readOnly && handler.writes())
			return Responses.error(403, "the method " + req.method
				+ " is not allowed, the server runs in read-only mode", req);
		log.trace("Call method {}", req.method);
		return handler.invoke(req);
	}

	/// Adds a listener that is notified after each call; it is called in the
	/// thread of the request, e.g. a server thread.
	public void addListener(Consumer<RpcCallEvent> listener) {
		if (listener != null) {
			listeners.add(listener);
		}
	}

	public void removeListener(Consumer<RpcCallEvent> listener) {
		listeners.remove(listener);
	}

	/// Returns the names of the methods that can be called, sorted by name. In
	/// read-only mode, methods that change something are not included.
	public List<String> methods() {
		return handlers.entrySet().stream()
			.filter(e -> !readOnly || !e.getValue().writes())
			.map(Map.Entry::getKey)
			.sorted()
			.toList();
	}

	private record Handler(Object instance, Method method, boolean writes) {

		RpcResponse invoke(RpcRequest req) {
			try {
				Object result = method.invoke(instance, req);
				if (!(result instanceof RpcResponse r))
					return Responses.error(500, result
						+ " is not an RpcResponse", req);
				return r;
			} catch (InvocationTargetException e) {
				// the method itself failed; the wrapper has no message
				var cause = e.getCause() != null ? e.getCause() : e;
				return failed(cause, req);
			} catch (Exception e) {
				return failed(e, req);
			}
		}

		private RpcResponse failed(Throwable e, RpcRequest req) {
			LoggerFactory.getLogger(RpcDispatcher.class)
				.error("failed to call method {}", req.method, e);
			return Responses.error(500, "Failed to call method "
				+ req.method + ": " + e, req);
		}
	}
}
