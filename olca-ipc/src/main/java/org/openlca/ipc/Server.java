package org.openlca.ipc;

import java.util.concurrent.TimeoutException;

import org.eclipse.jetty.ee11.servlet.ServletContextHandler;
import org.eclipse.jetty.ee11.servlet.ServletHolder;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.GracefulHandler;
import org.eclipse.jetty.util.thread.QueuedThreadPool;
import org.openlca.commons.Res;
import org.openlca.core.services.JsonResultService;
import org.openlca.core.services.ServerConfig;
import org.openlca.ipc.handlers.DataHandler;
import org.openlca.ipc.handlers.ExportHandler;
import org.openlca.ipc.handlers.HandlerContext;
import org.openlca.ipc.handlers.ResultHandler;
import org.openlca.ipc.handlers.RuntimeHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// The standalone IPC server. It serves the JSON-RPC protocol via an embedded
/// Jetty server on the port of the configuration, on all network interfaces.
public class Server {

	/// The version of the openLCA IPC API.
	public static final String API_VERSION = "2.1.0";

	private final Logger log = LoggerFactory.getLogger(getClass());
	private final ServerConfig config;
	private final RpcDispatcher dispatcher = new RpcDispatcher();
	private final org.eclipse.jetty.server.Server jetty;
	private final String threadName;

	public Server(ServerConfig config) {
		this.config = config;
		this.threadName = "olca-ipc-" + config.port();

		// We create the thread pool of the server to give its threads a known name
		// prefix, this is used to detect server threads in the `stop` method. (Note
		// this is not a thread pool to control the IPC requests; this is done in
		// the servlet instead,
		var threads = new QueuedThreadPool();
		threads.setName(threadName);
		jetty = new org.eclipse.jetty.server.Server(threads);

		var connector = new ServerConnector(jetty);
		connector.setPort(config.port()); // no host: all network interfaces
		jetty.addConnector(connector);

		var context = new ServletContextHandler();
		context.setContextPath("/");
		var servlet = new IpcServlet(dispatcher, config.threadCount());
		context.addServlet(new ServletHolder(servlet), "/*");

		// on stop, Jetty first stops accepting new connections and then waits
		// up to the stop timeout for running requests, e.g. so that the
		// response of `runtime/shutdown` is still sent
		jetty.setHandler(new GracefulHandler(context));
		jetty.setStopTimeout(1000);
	}

	public Server withDefaultHandlers() {
		log.info("Register default handlers");
		var cache = new Cache();
		var results = JsonResultService.of(config);
		var context = new HandlerContext(this, config, results, cache);
		register(new DataHandler(context));
		register(new ResultHandler(context));
		register(new RuntimeHandler(context));
		register(new ExportHandler(context));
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

	public int getListeningPort() {
		return config.port();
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

	/// Stops the server and disposes the configuration. It does not close the
	/// database. Errors are logged but not thrown, as a caller cannot handle
	/// them anyway.
	public void stop() {
		boolean isServerThread = Thread.currentThread()
			.getName()
			.startsWith(threadName + "-");
		if (isServerThread) {
			// the server is stopped from a request (`runtime/shutdown`); we need to
			// stop Jetty in a separate thread, as it waits for the running requests,
			// including this one, to finish
			new Thread(this::stopJetty, threadName + "-stop").start();
		} else {
			stopJetty();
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
