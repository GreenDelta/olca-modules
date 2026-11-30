package org.openlca.mcp.tools;

import java.util.Map;
import java.util.Optional;

import org.slf4j.LoggerFactory;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.LoggingLevel;
import io.modelcontextprotocol.spec.McpSchema.LoggingMessageNotification;
import io.modelcontextprotocol.spec.McpSchema.ProgressNotification;

/// A call of a tool: the arguments of the call and the connection to the
/// session of the client. Via the session, a tool can report progress, send
/// log messages, or, using [#exchange()] directly, ask the user for input
/// (elicitation) or use the language model of the client (sampling).
///
/// Notifications are sent on a best-effort basis: if the call has no session
/// (e.g. in tests), the client did not request progress notifications, or
/// sending fails, they are silently skipped and never fail the tool call.
public final class ToolCall {

	private final String tool;
	private final ToolArgs args;
	private final McpSyncServerExchange exchange;
	private final Object progressToken;

	/// Creates a new tool call.
	///
	/// @param tool          the name of the called tool
	/// @param args          the arguments of the call
	/// @param exchange      the session of the client; can be `null`
	/// @param progressToken the progress token of the request (from
	///                      `_meta.progressToken`); can be `null`
	public ToolCall(
		String tool, ToolArgs args,
		McpSyncServerExchange exchange, Object progressToken
	) {
		this.tool = tool;
		this.args = args != null ? args : new ToolArgs(null);
		this.exchange = exchange;
		this.progressToken = progressToken;
	}

	/// Creates a call with the given arguments without a client session, e.g.
	/// for calling a tool directly in tests.
	public static ToolCall of(String tool, Map<String, Object> args) {
		return new ToolCall(tool, new ToolArgs(args), null, null);
	}

	/// The name of the called tool.
	public String tool() {
		return tool;
	}

	public ToolArgs args() {
		return args;
	}

	/// The session of the client, if available, for features that are not
	/// covered by this class, like elicitation, sampling, or client info.
	public Optional<McpSyncServerExchange> exchange() {
		return Optional.ofNullable(exchange);
	}

	/// Returns `true` if the client requested progress notifications for this
	/// call.
	public boolean hasProgress() {
		return exchange != null && progressToken != null;
	}

	/// Reports the progress of a long-running tool call, e.g. `progress(3, 10,
	/// "linking processes")`. The progress value must increase with each call.
	///
	/// @param progress the progress so far
	/// @param total    the total, if known; can be `null`
	/// @param message  an optional message
	public void progress(double progress, Double total, String message) {
		if (!hasProgress())
			return;
		try {
			exchange.progressNotification(ProgressNotification
				.builder(progressToken, progress)
				.total(total)
				.message(message)
				.build());
		} catch (Exception e) {
			LoggerFactory.getLogger(getClass())
				.debug("failed to send progress of tool {}", tool, e);
		}
	}

	/// Sends a log message with level `INFO` to the client.
	public void log(String message) {
		log(LoggingLevel.INFO, message);
	}

	/// Sends a log message to the client; the client decides which levels it
	/// receives.
	public void log(LoggingLevel level, String message) {
		if (exchange == null || message == null)
			return;
		try {
			exchange.loggingNotification(LoggingMessageNotification
				.builder(level, message)
				.logger(tool)
				.build());
		} catch (Exception e) {
			LoggerFactory.getLogger(getClass())
				.debug("failed to send log message of tool {}", tool, e);
		}
	}
}
