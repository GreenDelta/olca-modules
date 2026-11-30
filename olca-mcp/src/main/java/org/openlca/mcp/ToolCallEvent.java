package org.openlca.mcp;

import java.time.Instant;

/// Information about a tool call, e.g. for displaying the activity of agents
/// in a user interface.
///
/// @param time    the start time of the call
/// @param tool    the name of the called tool
/// @param isError `true` if the call returned an error result
/// @param millis  the duration of the call in milliseconds
public record ToolCallEvent(
	Instant time, String tool, boolean isError, long millis) {
}
