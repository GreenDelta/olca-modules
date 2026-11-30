package org.openlca.mcp;

import org.openlca.core.services.ServerConfig;
import org.slf4j.LoggerFactory;

/// Starts a headless MCP server. The arguments are the same as for the IPC
/// server (see [ServerConfig]), e.g.:
///
/// ```
/// java -jar mcp-server.jar -db <database> [-data <data folder>]
///     [-port <port, default 8090>] [-readonly]
/// ```
///
/// The server runs until the process is terminated; the database is closed in
/// a shutdown hook.
public final class Main {

	private Main() {
	}

	public static void main(String[] args) {
		var log = LoggerFactory.getLogger(Main.class);
		try {
			var config = ServerConfig.parse(args);
			var port = config.args().containsKey("-port")
				? config.port()
				: McpServer.DEFAULT_PORT;
			var server = McpServer.of(config.db())
				.withPort(port)
				.withReadOnly(config.isReadonly())
				.withLibraries(config.libraries().orElse(null))
				.start();

			Runtime.getRuntime().addShutdownHook(new Thread(() -> {
				try {
					server.stop();
				} catch (Exception e) {
					log.error("failed to stop MCP server", e);
				}
				config.dispose();
				try {
					config.db().close();
				} catch (Exception e) {
					log.error("failed to close database", e);
				}
			}));

			System.out.println("openLCA MCP server running at " + server.url());
			server.join();
		} catch (Exception e) {
			System.err.println("failed to start MCP server: " + e.getMessage());
			log.error("failed to start MCP server", e);
			System.exit(1);
		}
	}
}
