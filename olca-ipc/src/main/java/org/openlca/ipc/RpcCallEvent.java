package org.openlca.ipc;

import java.time.Instant;

/// Information about a call of an IPC method, e.g. for displaying the
/// activity of clients in a user interface.
///
/// @param time    the start time of the call
/// @param method  the name of the called method
/// @param isError `true` if the call returned an error response
/// @param millis  the duration of the call in milliseconds
public record RpcCallEvent(
	Instant time, String method, boolean isError, long millis) {
}
