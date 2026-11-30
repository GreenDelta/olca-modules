package org.openlca.mcp;

/// An extension of the MCP server. Extensions register additional tools and
/// instructions when the server is created, e.g. tools of the openLCA
/// application that interact with the user interface. The core tools of this
/// module are registered in the same way (see
/// [org.openlca.mcp.tools.CoreTools]).
///
/// ```java
/// McpServer.of(db)
///   .withExtension(reg -> reg.tool(new MyTool(reg.context())))
///   .start();
/// ```
@FunctionalInterface
public interface McpExtension {

	/// Registers the tools and instructions of this extension. This method is
	/// called once for each server that is created.
	void contribute(McpRegistry registry);
}
