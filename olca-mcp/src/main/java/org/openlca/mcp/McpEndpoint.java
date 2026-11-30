package org.openlca.mcp;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.openlca.core.database.IDatabase;
import org.openlca.core.library.reader.LibReaderRegistry;
import org.openlca.mcp.McpRegistry.ToolSpec;
import org.openlca.mcp.tools.CoreTools;
import org.openlca.mcp.tools.DataSync;
import org.openlca.mcp.tools.ResultStore;
import org.openlca.mcp.tools.ToolArgs;
import org.openlca.mcp.tools.ToolCall;
import org.openlca.mcp.tools.ToolContext;
import org.openlca.mcp.tools.ToolResults;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.json.schema.jackson3.DefaultJsonSchemaValidator;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import jakarta.servlet.http.HttpServlet;
import tools.jackson.databind.json.JsonMapper;

/// The MCP protocol endpoint for a database, without an HTTP server. It
/// provides the streamable HTTP transport of the MCP Java SDK as a servlet that
/// is mounted under [#PATH] into a Jetty server: the standalone [McpServer]
/// does this, but the servlet can also be mounted into another server, e.g.
/// together with the IPC server.
///
/// Requests with an `Origin` or `Host` header other than `localhost` or
/// `127.0.0.1` are rejected (protection against DNS rebinding attacks).
public final class McpEndpoint implements AutoCloseable {

	/// The path of the endpoint.
	public static final String PATH = "/mcp";

	/// The version of the openLCA MCP API: the core tools with their names,
	/// arguments, and results. It is reported as the version in the server
	/// info and is independent of the version of the MCP protocol, which is
	/// negotiated by the SDK, and of the openLCA version. We use semantic
	/// versioning:
	///
	/// - major: breaking changes, e.g. renamed or removed tools or arguments
	/// - minor: compatible extensions, e.g. new tools or optional arguments
	/// - patch: fixes, e.g. of tool descriptions
	///
	/// History:
	///
	/// - 1.2.0: analysis tools `get_contributions`, `get_upstream_tree`
	/// - 1.1.0: calculation tools `calculate`, `get_result_overview`,
	///   `list_results`, `dispose_result`
	/// - 1.0.0: data tools
	public static final String API_VERSION = "1.2.0";

	/// The server info that is sent to the client when it connects.
	public static final McpSchema.Implementation SERVER_INFO =
		new McpSchema.Implementation(
			"openLCA",
			"openLCA MCP",
			API_VERSION,
			"Access to an openLCA database for life cycle assessment modelling",
			null,
			"https://www.openlca.org");

	private final Logger log = LoggerFactory.getLogger(getClass());
	private final IDatabase db;
	private final ResultStore results;
	private final List<McpSchema.Tool> tools;
	private final HttpServletStreamableServerTransportProvider transport;
	private final McpSyncServer mcp;
	private final List<Consumer<ToolCallEvent>> listeners =
		new CopyOnWriteArrayList<>();

	private McpEndpoint(Builder b) {
		this.db = b.db;

		// we set the JSON mapper and schema validator explicitly, because the
		// service-loader based discovery of the SDK does not work reliably in
		// an OSGi environment
		var jackson = JsonMapper.builder().build();
		McpJsonMapper json = new JacksonMcpJsonMapper(jackson);

		// collect the tools first, as this fails on invalid tool definitions,
		// and the transport starts background threads when it is created
		this.results = new ResultStore(db, b.libraries);
		var registry = new McpRegistry(
			ToolContext.of(db, b.sync, results), json);
		new CoreTools().contribute(registry);
		for (var ext : b.extensions) {
			ext.contribute(registry);
		}
		var specs = registry.tools().stream()
			.filter(spec -> !b.readOnly || isReadOnly(spec))
			.toList();
		this.tools = specs.stream().map(ToolSpec::definition).toList();

		var security = DefaultServerTransportSecurityValidator.builder()
			.allowedOrigins(List.of(
				"http://localhost:*",
				"http://127.0.0.1:*"))
			.allowedHosts(List.of(
				"localhost:*",
				"127.0.0.1:*"))
			.build();

		transport = HttpServletStreamableServerTransportProvider.builder()
			.jsonMapper(json)
			.mcpEndpoint(PATH)
			.httpHeaderValidator(security)
			// the session sweeper of the SDK (2.1.0) runs on a non-daemon
			// thread that is not stopped when the transport is closed; for a
			// local server, we do not need it: all sessions are closed when
			// the endpoint is closed
			.sessionSweepInterval(null)
			.build();

		mcp = io.modelcontextprotocol.server.McpServer.sync(transport)
			.serverInfo(SERVER_INFO)
			.instructions(registry.instructions())
			.jsonMapper(json)
			.jsonSchemaValidator(new DefaultJsonSchemaValidator(jackson))
			.capabilities(McpSchema.ServerCapabilities.builder()
				.tools(true)
				.build())
			.tools(specs.stream().map(this::specOf).toList())
			.build();
	}

	public static Builder of(IDatabase db) {
		return new Builder(db);
	}

	private static boolean isReadOnly(ToolSpec spec) {
		var annotations = spec.definition().annotations();
		return annotations != null
			&& Boolean.TRUE.equals(annotations.readOnlyHint());
	}

	private SyncToolSpecification specOf(ToolSpec spec) {
		return SyncToolSpecification.builder()
			.tool(spec.definition())
			.callHandler((exchange, req) -> call(spec, exchange, req))
			.build();
	}

	private CallToolResult call(
		ToolSpec spec, McpSyncServerExchange exchange, CallToolRequest req
	) {
		var tool = spec.tool();
		long start = System.currentTimeMillis();
		CallToolResult result;
		try {
			var progressToken = req.meta() != null
				? req.meta().get("progressToken")
				: null;
			var call = new ToolCall(
				tool.name(), new ToolArgs(req.arguments()), exchange, progressToken);
			result = tool.call(call);
		} catch (Exception e) {
			log.error("MCP tool call {} failed", tool.name(), e);
			result = ToolResults.error(
				"tool call failed: " + e.getClass().getSimpleName()
					+ ": " + e.getMessage());
		}
		var isError = result.isError() != null && result.isError();
		var event = new ToolCallEvent(Instant.ofEpochMilli(start), tool.name(),
			isError, System.currentTimeMillis() - start);
		log.trace("MCP tool call {}", event);
		for (var listener : listeners) {
			try {
				listener.accept(event);
			} catch (Exception e) {
				log.error("MCP tool call listener failed", e);
			}
		}
		return result;
	}

	/// The servlet of the endpoint; it must be mounted under [#PATH] with
	/// asynchronous support enabled.
	public HttpServlet servlet() {
		return transport;
	}

	public IDatabase db() {
		return db;
	}

	/// The definitions of the tools that are available in this endpoint.
	public List<McpSchema.Tool> tools() {
		return tools;
	}

	public void addListener(Consumer<ToolCallEvent> listener) {
		if (listener != null) {
			listeners.add(listener);
		}
	}

	public void removeListener(Consumer<ToolCallEvent> listener) {
		listeners.remove(listener);
	}

	/// The calculation results of this endpoint.
	public ResultStore results() {
		return results;
	}

	/// Closes all sessions of the endpoint and disposes all calculation
	/// results. It does not close the database.
	@Override
	public void close() {
		try {
			mcp.closeGracefully();
		} catch (Exception e) {
			log.warn("failed to close MCP sessions", e);
		}
		results.close();
	}

	public static final class Builder {

		private final IDatabase db;
		private final List<McpExtension> extensions = new ArrayList<>();
		private DataSync sync = DataSync.NONE;
		private boolean readOnly;
		private LibReaderRegistry libraries;

		private Builder(IDatabase db) {
			this.db = Objects.requireNonNull(db, "the database is required");
		}

		/// Sets the library readers for calculations with library data. The
		/// endpoint does not dispose the readers: the caller owns them and
		/// must dispose them after the endpoint was closed.
		public Builder withLibraries(LibReaderRegistry libraries) {
			this.libraries = libraries;
			return this;
		}

		/// Sets the synchronization of data changes, e.g. with the UI of the
		/// openLCA application. The default is [DataSync#NONE].
		public Builder withSync(DataSync sync) {
			this.sync = sync != null ? sync : DataSync.NONE;
			return this;
		}

		/// If set to `true`, only tools with the annotation `readOnlyHint=true`
		/// are available.
		public Builder withReadOnly(boolean readOnly) {
			this.readOnly = readOnly;
			return this;
		}

		/// Adds an extension that registers additional tools.
		public Builder withExtension(McpExtension extension) {
			if (extension != null) {
				extensions.add(extension);
			}
			return this;
		}

		public Builder withExtensions(Iterable<? extends McpExtension> exts) {
			if (exts != null) {
				for (var ext : exts) {
					withExtension(ext);
				}
			}
			return this;
		}

		public McpEndpoint build() {
			return new McpEndpoint(this);
		}
	}
}
