package org.openlca.mcp.tools;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import org.openlca.mcp.McpExtension;
import org.openlca.mcp.McpRegistry;

/// The core tools of the openLCA MCP server for searching, reading, writing,
/// and deleting data sets of a database. They are registered in every server,
/// together with the general instructions in `instructions.md`.
public final class CoreTools implements McpExtension {

	@Override
	public void contribute(McpRegistry reg) {
		reg.instructions(instructions());
		var ctx = reg.context();
		reg.tool(new SearchTool(ctx))
			.tool(new GetDataTool(ctx))
			.tool(new SaveDataTool(ctx))
			.tool(new DeleteDataTool(ctx))
			.tool(new GetProvidersTool(ctx))
			.tool(new GetUsagesTool(ctx))
			.tool(new GetParametersTool(ctx))
			.tool(new CreateProductSystemTool(ctx))
			.tool(new CalculateTool(ctx))
			.tool(new ResultOverviewTool(ctx))
			.tool(new ContributionsTool(ctx))
			.tool(new UpstreamTreeTool(ctx))
			.tool(new ListResultsTool(ctx))
			.tool(new DisposeResultTool(ctx));
	}

	/// Returns the general instructions that are sent to the agent when it
	/// connects to the server. They describe the data model and the typical
	/// workflow and are stored in the resource file `instructions.md` of the
	/// package `org.openlca.mcp`.
	private static String instructions() {
		var path = "/org/openlca/mcp/instructions.md";
		try (var stream = CoreTools.class.getResourceAsStream(path)) {
			if (stream == null)
				throw new IllegalStateException("MCP resource not found: " + path);
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(
				"failed to read MCP resource: " + path, e);
		}
	}
}
