package org.openlca.mcp.tools;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/// A tool of the openLCA MCP server. Tools are registered in an
/// [org.openlca.mcp.McpRegistry], either by the core tools of this module or
/// by extensions, e.g. of the openLCA application.
///
/// The definition of a tool (title, description, input schema, annotations)
/// is stored by default in the JSON file `schemas/<name>.json` next to the
/// tool class, i.e. in the resource folder of the package of the tool. It can
/// also be passed directly when the tool is registered.
public interface McpTool {

	/// The unique name of the tool, e.g. `search_data`, which is also the
	/// name of its definition file.
	String name();

	/// Executes the tool. The call contains the arguments and the session of
	/// the client, e.g. for reporting progress. Exceptions are caught by the
	/// server and returned as error results.
	CallToolResult call(ToolCall call);
}
