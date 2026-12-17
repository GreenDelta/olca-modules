package org.openlca.core.library;

import org.openlca.commons.Strings;
import org.openlca.core.database.IDatabase;
import org.openlca.core.database.NativeSql;
import org.openlca.core.model.Version;

import gnu.trove.list.array.TLongArrayList;
import gnu.trove.map.hash.TLongLongHashMap;
import gnu.trove.map.hash.TLongObjectHashMap;
import gnu.trove.set.hash.TLongHashSet;
import gnu.trove.stack.array.TLongArrayStack;

/// Removes data from product systems that became invalid when existing
/// database processes were turned into library processes. This happens when a
/// library is mounted on a database that already contains its data sets
/// without the library tag, see [MountAction#UPDATE] and [MountAction#RETAG].
///
/// A library process keeps only its quantitative reference in the database;
/// its other exchanges and its parameters are stored in the library. Thus, a
/// process link whose consuming process is a library process points to an
/// exchange that does not exist anymore. This cleanup:
///
/// 1. deletes all process links whose consuming process is a library process,
/// 2. removes the providers of these deleted links, including their supply
///    chains, from their product systems if they are not used anymore (not
///    connected to the reference process or to another process that is kept),
/// 3. deletes parameter redefinitions of product system parameter sets that
///    have a library process or library impact category as context, and
/// 4. increments the version and updates the last-change timestamp of each
///    changed product system, so that the change is visible as a local
///    modification, e.g. in version control.
///
/// The cleanup is idempotent: running it on a clean database changes nothing.
public class LibraryLinkCleanup implements Runnable {

	private final IDatabase db;
	private final NativeSql sql;
	private final TLongHashSet changedSystems = new TLongHashSet();

	private LibraryLinkCleanup(IDatabase db) {
		this.db = db;
		this.sql = NativeSql.on(db);
	}

	public static LibraryLinkCleanup of(IDatabase db) {
		return new LibraryLinkCleanup(db);
	}

	/// Returns the IDs of the product systems that were changed by this
	/// cleanup.
	public TLongHashSet changedSystems() {
		return new TLongHashSet(changedSystems);
	}

	@Override
	public void run() {
		var libProcesses = libraryIdsOf("tbl_processes");
		var libImpacts = libraryIdsOf("tbl_impact_categories");
		if (libProcesses.isEmpty() && libImpacts.isEmpty())
			return;

		if (!libProcesses.isEmpty()) {
			var dropped = deleteLinksOf(libProcesses);
			pruneProcesses(dropped);
		}
		var contexts = new TLongHashSet(libProcesses);
		contexts.addAll(libImpacts);
		deleteRedefsOf(contexts);

		if (changedSystems.isEmpty())
			return;
		incVersions();
		db.clearCache();
	}

	private TLongHashSet libraryIdsOf(String table) {
		var ids = new TLongHashSet();
		sql.query("select id, library from " + table, r -> {
			if (Strings.isNotBlank(r.getString(2))) {
				ids.add(r.getLong(1));
			}
			return true;
		});
		return ids;
	}

	/// Deletes the process links with a library process as consumer and returns
	/// the providers of the deleted links per product system.
	private TLongObjectHashMap<TLongHashSet> deleteLinksOf(
		TLongHashSet libProcesses
	) {
		var dropped = new TLongObjectHashMap<TLongHashSet>();
		var query = "select f_product_system, f_provider, f_process "
			+ "from tbl_process_links";
		sql.updateRows(query, r -> {
			if (!libProcesses.contains(r.getLong(3)))
				return true;
			long systemId = r.getLong(1);
			var providers = dropped.get(systemId);
			if (providers == null) {
				providers = new TLongHashSet();
				dropped.put(systemId, providers);
			}
			providers.add(r.getLong(2));
			changedSystems.add(systemId);
			r.deleteRow();
			return true;
		});
		return dropped;
	}

	/// Removes the supply chains of deleted links from their product systems
	/// when they are not used anymore. Starting from the providers of the
	/// deleted links, all upstream processes are candidates for removal. A
	/// candidate is kept when it is still connected to the reference process or
	/// to a process that is not a candidate. Other unlinked processes are kept,
	/// as they may have been added intentionally.
	private void pruneProcesses(TLongObjectHashMap<TLongHashSet> dropped) {
		if (dropped.isEmpty())
			return;

		// collect the remaining graphs of the changed systems
		var graphs = new TLongObjectHashMap<Graph>();
		for (long systemId : dropped.keys()) {
			graphs.put(systemId, new Graph());
		}
		sql.query("select id, f_reference_process from tbl_product_systems", r -> {
			var graph = graphs.get(r.getLong(1));
			if (graph != null) {
				graph.refProcess = r.getLong(2);
			}
			return true;
		});
		var processQuery = "select f_product_system, f_process "
			+ "from tbl_product_system_processes";
		sql.query(processQuery, r -> {
			var graph = graphs.get(r.getLong(1));
			if (graph != null) {
				graph.processes.add(r.getLong(2));
			}
			return true;
		});
		var linkQuery = "select f_product_system, f_process, f_provider "
			+ "from tbl_process_links";
		sql.query(linkQuery, r -> {
			var graph = graphs.get(r.getLong(1));
			if (graph != null) {
				graph.link(r.getLong(2), r.getLong(3));
			}
			return true;
		});

		var unused = new TLongObjectHashMap<TLongHashSet>();
		for (long systemId : dropped.keys()) {
			var ids = graphs.get(systemId).unusedOf(dropped.get(systemId));
			if (!ids.isEmpty()) {
				unused.put(systemId, ids);
			}
		}
		if (unused.isEmpty())
			return;

		// all consumers of an unused process are also unused, so that it is
		// enough to check the consumer (= f_process) of the links
		NativeSql.QueryResultHandler delete = r -> {
			var ids = unused.get(r.getLong(1));
			if (ids != null && ids.contains(r.getLong(2))) {
				r.deleteRow();
			}
			return true;
		};
		sql.updateRows(linkQuery, delete);
		sql.updateRows(processQuery, delete);
	}

	/// Deletes the parameter redefinitions of product system parameter sets
	/// that have one of the given library data sets as context. The parameters
	/// of library data sets are not stored in the database.
	private void deleteRedefsOf(TLongHashSet contexts) {
		if (contexts.isEmpty())
			return;

		// map the parameter sets to their product systems; redefinitions
		// of other owners (e.g. project variants) are not touched
		var setSystems = new TLongLongHashMap();
		sql.query(
			"select id, f_product_system from tbl_parameter_redef_sets", r -> {
				setSystems.put(r.getLong(1), r.getLong(2));
				return true;
			});
		if (setSystems.isEmpty())
			return;

		var query = "select f_owner, f_context from tbl_parameter_redefs";
		sql.updateRows(query, r -> {
			long ownerId = r.getLong(1);
			if (!setSystems.containsKey(ownerId))
				return true;
			if (!contexts.contains(r.getLong(2)))
				return true;
			changedSystems.add(setSystems.get(ownerId));
			r.deleteRow();
			return true;
		});
	}

	private void incVersions() {
		long now = System.currentTimeMillis();
		var query = "select id, version, last_change from tbl_product_systems";
		sql.updateRows(query, r -> {
			if (!changedSystems.contains(r.getLong(1)))
				return true;
			var version = new Version(r.getLong(2));
			version.incUpdate();
			r.updateLong(2, version.getValue());
			r.updateLong(3, now);
			r.updateRow();
			return true;
		});
	}

	/// The processes and remaining links of a product system.
	private static class Graph {

		long refProcess;
		final TLongHashSet processes = new TLongHashSet();
		final TLongObjectHashMap<TLongArrayList> providers =
			new TLongObjectHashMap<>();

		void link(long process, long provider) {
			processes.add(process);
			var list = providers.get(process);
			if (list == null) {
				list = new TLongArrayList();
				providers.put(process, list);
			}
			list.add(provider);
		}

		/// Returns the given processes and their upstream processes that are not
		/// connected to the rest of the system anymore.
		TLongHashSet unusedOf(TLongHashSet dropped) {
			var unused = upstreamOf(dropped);
			var roots = new TLongHashSet(processes);
			roots.removeAll(unused);
			roots.add(refProcess);
			unused.removeAll(upstreamOf(roots));
			return unused;
		}

		/// Returns the given processes and everything upstream of them.
		private TLongHashSet upstreamOf(TLongHashSet starts) {
			var visited = new TLongHashSet(starts);
			var stack = new TLongArrayStack();
			for (long id : starts.toArray()) {
				stack.push(id);
			}
			while (stack.size() > 0) {
				var next = providers.get(stack.pop());
				if (next == null)
					continue;
				for (int i = 0; i < next.size(); i++) {
					long id = next.get(i);
					if (visited.add(id)) {
						stack.push(id);
					}
				}
			}
			return visited;
		}
	}
}
