package org.openlca.mcp;

import java.util.function.Consumer;

import org.eclipse.jetty.ee11.servlet.ServletContextHandler;
import org.eclipse.jetty.ee11.servlet.ServletHolder;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.util.thread.QueuedThreadPool;
import org.openlca.commons.Res;
import org.openlca.core.database.IDatabase;
import org.openlca.core.library.reader.LibReaderRegistry;
import org.openlca.core.services.DataSync;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// A standalone MCP server: an embedded Jetty server with an [McpEndpoint].
/// The server is only bound to the loopback interface.
///
/// ```java
/// var server = McpServer.of(db)
///   .withPort(8090)
///   .withExtension(myExtension)
///   .start()
///   .orElseThrow();
/// // ...
/// server.stop();
/// ```
///
/// The threads of the server are daemon threads, so that a running server
/// never blocks the shutdown of an application. To keep a headless process
/// alive, call [#join()].
public final class McpServer {

	public static final int DEFAULT_PORT = 8090;

	private final Logger log = LoggerFactory.getLogger(getClass());
	private final McpEndpoint endpoint;
	private final int port;
	private final Server jetty;

	private McpServer(McpEndpoint endpoint, int port) {
		this.endpoint = endpoint;
		this.port = port;

		var threads = new QueuedThreadPool();
		threads.setName("olca-mcp-" + port);
		threads.setDaemon(true);

		jetty = new Server(threads);
		var connector = new ServerConnector(jetty);
		connector.setHost("127.0.0.1");
		connector.setPort(port);
		jetty.addConnector(connector);

		var context = new ServletContextHandler();
		context.setContextPath("/");
		var servlet = new ServletHolder(endpoint.servlet());
		servlet.setAsyncSupported(true);
		context.addServlet(servlet, McpEndpoint.PATH);
		jetty.setHandler(context);
		jetty.setStopTimeout(2000);
	}

	public static Builder of(IDatabase db) {
		return new Builder(McpEndpoint.of(db));
	}

	/// Creates a server for an endpoint that is already configured, e.g. when
	/// the same endpoint configuration is also used in another server.
	public static Builder of(McpEndpoint.Builder endpoint) {
		return new Builder(endpoint);
	}

	/// Stops the server and closes all sessions. It does not close the
	/// database. Errors are logged but not thrown, as a caller cannot handle
	/// them anyway.
	public void stop() {
		endpoint.close();
		try {
			jetty.stop();
			log.info("stopped MCP server at {}", url());
		} catch (Exception e) {
			log.error("failed to stop Jetty server of MCP server", e);
		}
	}

	/// Blocks the current thread until the server is stopped.
	public void join() throws InterruptedException {
		jetty.join();
	}

	public McpEndpoint endpoint() {
		return endpoint;
	}

	public IDatabase db() {
		return endpoint.db();
	}

	public int port() {
		return port;
	}

	public String url() {
		return "http://127.0.0.1:" + port + McpEndpoint.PATH;
	}

	public void addListener(Consumer<ToolCallEvent> listener) {
		endpoint.addListener(listener);
	}

	public void removeListener(Consumer<ToolCallEvent> listener) {
		endpoint.removeListener(listener);
	}

	public static final class Builder {

		private final McpEndpoint.Builder endpoint;
		private int port = DEFAULT_PORT;

		private Builder(McpEndpoint.Builder endpoint) {
			this.endpoint = endpoint;
		}

		public Builder withPort(int port) {
			this.port = port;
			return this;
		}

		/// See [McpEndpoint.Builder#withSync(DataSync)].
		public Builder withSync(DataSync sync) {
			endpoint.withSync(sync);
			return this;
		}

		/// See [McpEndpoint.Builder#withReadOnly(boolean)].
		public Builder withReadOnly(boolean readOnly) {
			endpoint.withReadOnly(readOnly);
			return this;
		}

		/// See [McpEndpoint.Builder#withLibraries(LibReaderRegistry)].
		public Builder withLibraries(LibReaderRegistry libraries) {
			endpoint.withLibraries(libraries);
			return this;
		}

		public Builder withExtension(McpExtension extension) {
			endpoint.withExtension(extension);
			return this;
		}

		public Builder withExtensions(Iterable<? extends McpExtension> exts) {
			endpoint.withExtensions(exts);
			return this;
		}

		/// Creates and starts the server. Returns an error if a tool definition
		/// is invalid or the server could not be started, e.g. when the port is
		/// already in use.
		public Res<McpServer> start() {
			McpServer server;
			try {
				server = new McpServer(endpoint.build(), port);
			} catch (Exception e) {
				return Res.error("failed to create MCP server", e);
			}
			try {
				server.jetty.start();
			} catch (Exception e) {
				server.stop();
				return Res.error("failed to start MCP server on port " + port, e);
			}
			server.log.info("started MCP server at {}", server.url());
			return Res.ok(server);
		}
	}
}
