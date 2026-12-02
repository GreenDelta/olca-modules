package org.openlca.mcp.tools;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import org.openlca.commons.Strings;
import org.openlca.core.model.ModelType;
import org.openlca.core.model.descriptors.RootDescriptor;
import org.openlca.jsonld.Json;
import org.openlca.jsonld.output.JsonRefs;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/// Searches data sets by name and returns compact references. All words of the
/// query must occur in the name (case-insensitive); the results are ranked by
/// exact matches, prefix matches, and name length.
class SearchTool implements McpTool {

	private static final int DEFAULT_LIMIT = 50;
	private static final int MAX_LIMIT = 500;

	private final ToolContext ctx;

	SearchTool(ToolContext ctx) {
		this.ctx = ctx;
	}

	@Override
	public String name() {
		return "search_data";
	}

	@Override
	public CallToolResult call(ToolCall call) {
		var args = call.args();
		var typeArg = args.string("type");
		var type = args.modelType("type");
		if (typeArg.isPresent() && type.isEmpty())
			return ToolResults.error("unknown data set type: " + typeArg.get());

		var types = type.map(List::of)
			.orElseGet(() -> List.of(ModelType.values()));
		var matches = matchesOf(types, Query.of(args));
		int limit = Math.clamp(args.integer("limit", DEFAULT_LIMIT), 1, MAX_LIMIT);
		int offset = Math.max(0, args.integer("offset", 0));
		return ToolResults.json(pageOf(matches, offset, limit));
	}

	/// Returns the matching data sets of the given types, sorted by rank.
	private List<Match> matchesOf(List<ModelType> types, Query query) {
		var db = ctx.db();
		var refs = JsonRefs.of(db).withLibraryFields(true);
		var matches = new ArrayList<Match>();
		for (var t : types) {
			for (var d : db.getDescriptors(t.getModelClass())) {
				int rank = query.rankOf(d);
				if (rank < 0)
					continue;
				var ref = refs.asRef(d);
				if (query.isInCategory(ref)) {
					matches.add(new Match(rank, d.name != null ? d.name : "", ref));
				}
			}
		}
		matches.sort(Comparator
			.comparingInt(Match::rank)
			.thenComparingInt(m -> m.name().length())
			.thenComparing(Match::name, String.CASE_INSENSITIVE_ORDER));
		return matches;
	}

	private static JsonObject pageOf(List<Match> matches, int offset, int limit) {
		var items = new JsonArray();
		for (int i = offset; i < matches.size() && items.size() < limit; i++) {
			items.add(matches.get(i).ref());
		}
		var result = new JsonObject();
		result.addProperty("total", matches.size());
		result.addProperty("offset", offset);
		result.add("items", items);
		return result;
	}

	private record Match(int rank, String name, JsonObject ref) {
	}

	/// The search query.
	///
	/// @param text           the query text, e.g. a name or an ID
	/// @param terms          the words of the query in lower case
	/// @param categoryPrefix an optional prefix of the category path in lower
	///                       case; can be `null`
	private record Query(String text, List<String> terms, String categoryPrefix) {

		static Query of(ToolArgs args) {
			var text = args.string("query").orElse("");
			var terms = Arrays.stream(text.toLowerCase(Locale.ROOT).split("\\s+"))
				.filter(Strings::isNotBlank)
				.toList();
			var categoryPrefix = args.string("category")
				.map(s -> s.toLowerCase(Locale.ROOT))
				.orElse(null);
			return new Query(text, terms, categoryPrefix);
		}

		/// Returns the rank of the descriptor for this query (lower is better)
		/// or `-1` if it does not match.
		int rankOf(RootDescriptor d) {
			if (terms.isEmpty())
				return 3;
			if (text.equals(d.refId))
				return 0;
			if (d.name == null)
				return -1;
			var name = d.name.toLowerCase(Locale.ROOT);
			for (var term : terms) {
				if (!name.contains(term))
					return -1;
			}
			var q = text.toLowerCase(Locale.ROOT);
			if (name.equals(q))
				return 0;
			if (name.startsWith(q))
				return 1;
			return 2;
		}

		/// Returns `true` if no category prefix is given or if the category
		/// path of the given reference starts with that prefix.
		boolean isInCategory(JsonObject ref) {
			if (categoryPrefix == null)
				return true;
			var path = Json.getString(ref, "category");
			return path != null
				&& path.toLowerCase(Locale.ROOT).startsWith(categoryPrefix);
		}
	}
}
