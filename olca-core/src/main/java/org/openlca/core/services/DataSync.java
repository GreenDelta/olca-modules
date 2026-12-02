package org.openlca.core.services;

import org.openlca.core.model.descriptors.RootDescriptor;

/// Synchronizes data changes of servers (e.g. the MCP or IPC server) with the
/// environment in which they run, e.g. the navigation and editors of the
/// openLCA application. The servers only use this interface and do not depend
/// on the UI directly.
public interface DataSync {

	/// A synchronization that does nothing, e.g. for headless servers.
	DataSync NONE = new DataSync() {
	};

	/// Returns an error message if the given data set cannot be modified by a
	/// server at the moment, e.g. when it is opened in an editor with unsaved
	/// changes. Returns `null` if the data set can be modified.
	default String checkModifiable(RootDescriptor d) {
		return null;
	}

	/// Called after the given data set was created or updated.
	default void saved(RootDescriptor d) {
	}

	/// Called after the given data set was deleted.
	default void deleted(RootDescriptor d) {
	}
}
