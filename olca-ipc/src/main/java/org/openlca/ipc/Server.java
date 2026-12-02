package org.openlca.ipc;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

import org.eclipse.jetty.ee11.servlet.ServletContextHandler;
import org.eclipse.jetty.ee11.servlet.ServletHolder;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.GracefulHandler;
import org.eclipse.jetty.util.thread.QueuedThreadPool;
import org.openlca.commons.Res;
import org.openlca.core.services.DataSync;
import org.openlca.core.services.JsonResultService;
import org.openlca.core.services.ServerConfig;
import org.openlca.ipc.handlers.DataHandler;
import org.openlca.ipc.handlers.ExportHandler;
import org.openlca.ipc.handlers.HandlerContext;
import org.openlca.ipc.handlers.ResultHandler;
import org.openlca.ipc.handlers.RuntimeHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.http.HttpServlet;

/// The standalone IPC server. It serves the JSON-RPC protocol via an embedded
/// Jetty server with a given configuration (see [ServerConfig]). Further
/// servlets can be mounted into the server, e.g. for serving static files.
public class Server {

	/// The version of the openLCA IPC API.
	public static final String API_VERSION = "2.1.0";

	private final Logger log = LoggerFactory.getLogger(getClass());
	private final ServerConfig config;
	private final RpcDispatcher dispatcher;
	private final JsonResultService results;
	private final org.eclipse.jetty.server.Server jetty;
	private final ServerConnector connector;
	private final ServletContextHandler context;
	private final String threadName;

	public Server(ServerConfig config) {
		this.config = config;
		this.dispatcher = new RpcDispatcher(config.isReadonly());
		this.results = JsonResultService.of(config);
		this.threadName = "olca-ipc-" + config.port();

		// We create the thread pool of the server to give its threads a known name
		// prefix, this is used to detect server threads in the `stop` method. (Note
		// this is not a thread pool to control the IPC requests; this is done in
		// the servlet instead,
		var threads = new QueuedThreadPool();
		threads.setName(threadName);
		jetty = new org.eclipse.jetty.server.Server(threads);

		// without host, the server listens on all network interfaces
		connector = new ServerConnector(jetty);
		connector.setPort(config.port());
		config.host().ifPresent(connector::setHost);
		jetty.addConnector(connector);

		context = new ServletContextHandler();
		context.setContextPath("/");
		var servlet = new IpcServlet(dispatcher, config);
		context.addServlet(new ServletHolder(servlet), "/*");

		// on stop, Jetty first stops accepting new connections and then waits
		// up to the stop timeout for running requests, e.g. so that the
		// response of `runtime/shutdown` is still sent
		jetty.setHandler(new GracefulHandler(context));
		jetty.setStopTimeout(1000);
	}

	public Server withDefaultHandlers() {
		return withDefaultHandlers(DataSync.NONE);
	}

	/// Registers the default handlers. Data changes are synchronized with the
	/// given [DataSync], e.g. with the editors of the openLCA application.
	public Server withDefaultHandlers(DataSync sync) {
		log.info("Register default handlers");
		var context = new HandlerContext(this, config, results, sync);
		register(new DataHandler(context));
		register(new ResultHandler(context));
		register(new RuntimeHandler(context));
		register(new ExportHandler(context));
		return this;
	}

	/// Mounts the given servlet under the given path specification, e.g.
	/// `/files/*`. Requests that match this path are handled by that servlet
	/// instead of the JSON-RPC servlet, which is mounted under `/*`. This must
	/// be called before the server is started.
	public Server withServlet(String pathSpec, HttpServlet servlet) {
		var holder = new ServletHolder(servlet);
		holder.setAsyncSupported(true); // e.g. required by MCP servlets
		context.addServlet(holder, pathSpec);
		return this;
	}

	/// Registers the `Rpc` annotated methods of the given handler as request
	/// handlers.
	public void register(Object handler) {
		dispatcher.register(handler);
	}

	/// Returns the dispatcher with the registered RPC methods of this server.
	public RpcDispatcher dispatcher() {
		return dispatcher;
	}

	/// Returns the calculation results of this server. They are disposed when
	/// the server is stopped.
	public JsonResultService results() {
		return results;
	}

	/// Returns the port on which the server listens. With port `0` in the
	/// configuration, this is the free port that was selected when the server
	/// was started.
	public int getListeningPort() {
		int port = connector.getLocalPort();
		return port > 0 ? port : config.port();
	}

	/// Starts the server. Returns an error if the server could not be started,
	/// e.g. when the port is already in use.
	public Res<Void> start() {
		try {
			jetty.start();
			return Res.ok();
		} catch (Exception e) {
			stopJetty();
			return Res.error(
				"failed to start IPC server on port " + config.port(), e);
		}
	}

	/// Stops the server, disposes all calculation results, and disposes the
	/// configuration. It does not close the database. Errors are logged but not
	/// thrown, as a caller cannot handle them anyway.
	public void stop() {
		boolean isServerThread = Thread.currentThread()
			.getName()
			.startsWith(threadName + "-");
		if (isServerThread) {
			// the server is stopped from a request (`runtime/shutdown`); we need to
			// stop it in a separate thread, as Jetty waits for the running
			// requests, including this one, to finish
			new Thread(this::shutdown, threadName + "-stop").start();
		} else {
			shutdown();
		}
	}

	/// Stops the server in this order: first Jetty, so that no new requests
	/// arrive, then the calculations, and finally the configuration, as its
	/// library readers can be used by running calculations until then.
	private void shutdown() {
		stopJetty();
		if (!results.close(Duration.ofSeconds(10))) {
			log.warn("a calculation is still running after stopping the server");
		}
		config.dispose();
	}

	private void stopJetty() {
		try {
			jetty.stop();
		} catch (TimeoutException e) {
			// the graceful shutdown timed out, e.g. because clients keep idle
			// connections open; Jetty is stopped anyway in this case
			log.debug("graceful shutdown of IPC server timed out", e);
		} catch (Exception e) {
			log.error("failed to stop IPC server", e);
		}
	}

	/// Starts a standalone server with the options of [ServerConfig].
	public static void main(String[] args) {
		var log = LoggerFactory.getLogger(Server.class);
		try {
			log.info("parse server configuration");
			var config = ServerConfig.parse(args);
			var server = new Server(config).withDefaultHandlers();

			// register a shutdown hook
			Runtime.getRuntime().addShutdownHook(new Thread(() -> {

				log.info("shutdown server");
				server.stop();

				// close the database
				try {
					config.db().close();
				} catch (Exception e) {
					log.error("failed to close database");
				}
			}));

			log.info("start the server");
			var res = server.start();
			if (res.isError()) {
				System.err.println(res.error());
				log.error(res.error());
			}

		} catch (Exception e) {
			System.err.println("failed to start server: " + e.getMessage());
			log.error("failed to start server", e);
		}
	}

}
