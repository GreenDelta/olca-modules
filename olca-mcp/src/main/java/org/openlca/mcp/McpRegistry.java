package org.openlca.mcp;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.openlca.commons.Strings;
import org.openlca.mcp.tools.McpTool;
import org.openlca.mcp.tools.ToolArgs;
import org.openlca.mcp.tools.ToolContext;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;

/// Collects the tools and instructions of an MCP server. The registry is
/// passed to the [McpExtension]s when a server is created. Errors in tool
/// definitions throw an exception, so that they are detected when the server
/// is created and not when an agent calls a tool.
public final class McpRegistry {

	/// A tool together with its definition.
	///
	/// @param changesData `true` if the tool can change the database; such
	///                    tools are not available when the server runs in
	///                    read-only mode
	public record ToolSpec(
		McpSchema.Tool definition, McpTool tool, boolean changesData) {
	}

	private final ToolContext context;
	private final McpJsonMapper json;
	private final Map<String, ToolSpec> tools = new LinkedHashMap<>();
	private final List<String> instructions = new ArrayList<>();

	McpRegistry(ToolContext context, McpJsonMapper json) {
		this.context = context;
		this.json = json;
	}

	/// The shared context of the tools: database, data service, and the
	/// synchronization of data changes.
	public ToolContext context() {
		return context;
	}

	/// Registers a tool with its definition from the resource file
	/// `schemas/<tool name>.json` in the package of the tool class.
	public McpRegistry tool(McpTool tool) {
		return tool(tool, definitionOf(tool));
	}

	/// Registers a tool with the given definition in the JSON format of the MCP
	/// tool definition (name, title, description, inputSchema, annotations).
	public McpRegistry tool(McpTool tool, String jsonDefinition) {
		return tool(tool, parse(tool, jsonDefinition));
	}

	/// Registers a tool that does not change the database, although it is not
	/// read-only in the sense of MCP (`readOnlyHint`), e.g. a tool that writes
	/// files. In contrast to other tools that are not read-only, such a tool is
	/// also available when the server runs in read-only mode. The definition
	/// is read from the resource file `schemas/<tool name>.json` in the package
	/// of the tool class, like in [#tool(McpTool)].
	public McpRegistry toolWithoutDataChanges(McpTool tool) {
		return add(tool, definitionOf(tool), false);
	}

	/// Like [#toolWithoutDataChanges(McpTool)], but with the given definition
	/// in the JSON format of the MCP tool definition.
	public McpRegistry toolWithoutDataChanges(
		McpTool tool, String jsonDefinition
	) {
		return add(tool, parse(tool, jsonDefinition), false);
	}

	/// Registers a tool with the given definition.
	public McpRegistry tool(McpTool tool, McpSchema.Tool definition) {
		var annotations = definition != null ? definition.annotations() : null;
		boolean readOnly = annotations != null
			&& Boolean.TRUE.equals(annotations.readOnlyHint());
		return add(tool, definition, !readOnly);
	}

	private McpRegistry add(
		McpTool tool, McpSchema.Tool definition, boolean changesData
	) {
		if (tool == null || definition == null)
			throw new IllegalArgumentException("tool and definition are required");
		var name = tool.name();
		if (Strings.isBlank(name))
			throw new IllegalArgumentException(
				"the tool " + tool.getClass() + " has no name");
		if (!name.equals(definition.name()))
			throw new IllegalStateException("the definition of MCP tool '" + name
				+ "' has a different name: " + definition.name());
		if (tools.containsKey(name))
			throw new IllegalStateException(
				"an MCP tool '" + name + "' is already registered");
		checkTypeEnum(definition);
		tools.put(name, new ToolSpec(definition, tool, changesData));
		return this;
	}

	private McpSchema.Tool parse(McpTool tool, String jsonDefinition) {
		try {
			return json.readValue(jsonDefinition, McpSchema.Tool.class);
		} catch (IOException e) {
			throw new UncheckedIOException(
				"invalid definition of MCP tool '" + tool.name() + "'", e);
		}
	}

	/// Adds a section to the instructions that are sent to the agent when it
	/// connects to the server, e.g. to describe the workflow with the tools of
	/// an extension.
	public McpRegistry instructions(String markdown) {
		if (Strings.isNotBlank(markdown)) {
			instructions.add(markdown.strip());
		}
		return this;
	}

	List<ToolSpec> tools() {
		return List.copyOf(tools.values());
	}

	String instructions() {
		return String.join("\n\n", instructions);
	}

	private McpSchema.Tool definitionOf(McpTool tool) {
		var path = "schemas/" + tool.name() + ".json";
		try (var stream = tool.getClass().getResourceAsStream(path)) {
			if (stream == null)
				throw new IllegalStateException("no definition found for MCP tool '"
					+ tool.name() + "': " + path + " next to " + tool.getClass());
			return json.readValue(stream.readAllBytes(), McpSchema.Tool.class);
		} catch (IOException e) {
			throw new UncheckedIOException(
				"invalid definition of MCP tool '" + tool.name() + "' in " + path, e);
		}
	}

	/// The values of a `type` property are data set types, which are listed
	/// in the tool definitions. We check that they match the model types, as
	/// they could get out of sync when the model changes.
	private static void checkTypeEnum(McpSchema.Tool tool) {
		if (tool.inputSchema() == null
			|| !(tool.inputSchema().get("properties") instanceof Map<?, ?> props)
			|| !(props.get("type") instanceof Map<?, ?> type)
			|| !(type.get("enum") instanceof List<?> values))
			return;
		for (var value : values) {
			if (ToolArgs.modelTypeOf(String.valueOf(value)) == null)
				throw new IllegalStateException("the definition of MCP tool '"
					+ tool.name() + "' contains an unknown data set type: " + value);
		}
	}
}
