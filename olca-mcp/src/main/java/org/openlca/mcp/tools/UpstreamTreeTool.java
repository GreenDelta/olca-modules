package org.openlca.mcp.tools;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import org.openlca.commons.Strings;
import org.openlca.core.matrix.index.TechFlow;
import org.openlca.core.results.LcaResult;
import org.openlca.core.results.UpstreamNode;
import org.openlca.core.results.UpstreamTree;
import org.openlca.core.services.Response;
import org.openlca.jsonld.output.JsonRefs;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/// Returns a node of the upstream tree of an impact category, inventory flow,
/// or the costs, together with its largest child nodes. The result of a node
/// is the total result of that process in the supply chain of its parent,
/// including its own upstream chain. An agent expands the tree step by step
/// by passing the `path` of a returned node, e.g. to find hotspots in the
/// supply chain.
///
/// The path of a node is the sequence of the technosphere flows from the root
/// to that node, encoded like in the IPC protocol:
/// `<provider-id>::<flow-id>/<provider-id>::<flow-id>/...`
class UpstreamTreeTool implements McpTool {

	private static final int DEFAULT_LIMIT = 10;
	private static final int MAX_LIMIT = 100;

	private final ToolContext ctx;

	UpstreamTreeTool(ToolContext ctx) {
		this.ctx = ctx;
	}

	@Override
	public String name() {
		return "get_upstream_tree";
	}

	@Override
	public CallToolResult call(ToolCall call) {
		var args = call.args();
		var id = args.string("resultId").orElse(null);
		if (id == null)
			return ToolResults.error("a resultId is required");
		var r = ctx.results().withResult(id, result -> nodeOf(id, result, args));
		return r.isError()
			? ToolResults.error(r.error())
			: ToolResults.json(r.value());
	}

	/// Returns the node with the `path` of the arguments together with its
	/// largest child nodes.
	private Response<JsonObject> nodeOf(
		String id, LcaResult result, ToolArgs args
	) {
		var indicator = ResultIndicator.of(args, result);
		if (indicator.isError())
			return Response.error(indicator.error());
		var tree = indicator.value().upstreamTreeOf(result);
		var path = args.string("path").orElse("");
		var node = select(tree, path);
		if (node == null)
			return Response.error("no node found for path: " + path
				+ "; use the path of a node returned by this tool");

		var refs = JsonRefs.of(ctx.db()).withLibraryFields(true);
		double total = tree.root.result();
		var nodePath = Strings.isBlank(path) ? keyOf(node.provider()) : path;
		var obj = new JsonObject();
		obj.addProperty("resultId", id);
		obj.add("indicator", indicator.value().ref(ctx.db(), refs));
		obj.addProperty("total", total);
		obj.add("node", encode(node, nodePath, total, refs));

		int limit = Math.clamp(args.integer("limit", DEFAULT_LIMIT), 1, MAX_LIMIT);
		putChilds(obj, tree.childs(node), nodePath, total, limit, refs);
		return Response.of(obj);
	}

	/// Adds the largest child nodes (up to the given limit) to the given object;
	/// the other child nodes are summed up as `others`.
	private static void putChilds(
		JsonObject obj, List<UpstreamNode> childs, String parentPath,
		double total, int limit, JsonRefs refs
	) {
		var sorted = new ArrayList<>(childs);
		sorted.sort(Comparator.comparingDouble(
			(UpstreamNode n) -> Math.abs(n.result())).reversed());
		var array = new JsonArray();
		double rest = 0;
		int restCount = 0;
		for (int i = 0; i < sorted.size(); i++) {
			var child = sorted.get(i);
			if (i >= limit) {
				rest += child.result();
				restCount++;
				continue;
			}
			var childPath = parentPath + "/" + keyOf(child.provider());
			array.add(encode(child, childPath, total, refs));
		}
		obj.add("childs", array);
		if (restCount > 0) {
			var others = new JsonObject();
			others.addProperty("count", restCount);
			others.addProperty("result", rest);
			ContributionsTool.putShare(others, rest, total);
			obj.add("others", others);
		}
	}

	/// Selects the node with the given path; an empty path selects the root.
	/// Returns `null` if there is no such node.
	private static UpstreamNode select(UpstreamTree tree, String path) {
		if (Strings.isBlank(path))
			return tree.root;
		var keys = path.split("/");
		if (!Objects.equals(keys[0], keyOf(tree.root.provider())))
			return null;
		var node = tree.root;
		for (int i = 1; i < keys.length; i++) {
			UpstreamNode next = null;
			for (var child : tree.childs(node)) {
				if (Objects.equals(keys[i], keyOf(child.provider()))) {
					next = child;
					break;
				}
			}
			if (next == null)
				return null;
			node = next;
		}
		return node;
	}

	private static String keyOf(TechFlow techFlow) {
		return techFlow.provider().refId + "::" + techFlow.flow().refId;
	}

	private static JsonObject encode(
		UpstreamNode node, String path, double total, JsonRefs refs
	) {
		var obj = ContributionsTool.techFlowRef(node.provider(), refs);
		obj.addProperty("path", path);
		obj.addProperty("result", node.result());
		ContributionsTool.putShare(obj, node.result(), total);
		obj.addProperty("directContribution", node.directContribution());
		obj.addProperty("requiredAmount", node.requiredAmount());
		return obj;
	}
}
