package org.openlca.ipc;

import java.net.InetAddress;
import java.net.URI;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;

/// Checks if the IPC server accepts a request. This protects the server
/// against web pages that call it from a browser of the user:
///
/// - Requests without an `Origin` header are accepted. Browsers send this
///   header with each `POST` request, other clients like Python or Java
///   programs do not.
/// - Requests from pages of the server itself are accepted, e.g. from a
///   widget that is served by the server. These pages have the origin
///   `http://localhost`, `http://127.0.0.1`, or `http://[::1]` with the port
///   of the server.
/// - Requests from other web pages are only accepted when browser access is
///   allowed.
///
/// In addition, a request that comes in over a loopback address must have a
/// local host name in its `Host` header. This protects against DNS rebinding:
/// a web page of a foreign domain whose name is then resolved to `127.0.0.1`
/// to bypass the origin check of the browser.
final class RequestCheck {

	private static final Set<String> LOCAL_HOSTS = Set.of(
		"localhost", "127.0.0.1", "[::1]", "::1");

	private RequestCheck() {
	}

	/// Returns an error message if the request is not accepted, or `null` if
	/// it is accepted.
	static String errorOf(HttpServletRequest req, boolean allowBrowser) {
		if (isLoopback(req.getLocalAddr())
			&& !LOCAL_HOSTS.contains(req.getServerName()))
			return "invalid host: " + req.getServerName();
		var origin = req.getHeader("Origin");
		if (origin == null
			|| allowBrowser
			|| isOwnOrigin(origin, req.getLocalPort()))
			return null;
		return "requests from web pages are not allowed: " + origin;
	}

	private static boolean isLoopback(String address) {
		try {
			// the address is an IP literal, so there is no DNS lookup
			return InetAddress.getByName(address).isLoopbackAddress();
		} catch (Exception e) {
			return false;
		}
	}

	private static boolean isOwnOrigin(String origin, int port) {
		try {
			var uri = URI.create(origin);
			int originPort = uri.getPort() < 0 ? 80 : uri.getPort();
			return "http".equals(uri.getScheme())
				&& LOCAL_HOSTS.contains(uri.getHost())
				&& originPort == port;
		} catch (Exception e) {
			return false;
		}
	}
}
