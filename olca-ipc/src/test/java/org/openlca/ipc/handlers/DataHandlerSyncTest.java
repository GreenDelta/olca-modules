package org.openlca.ipc.handlers;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.openlca.core.DataDir;
import org.openlca.core.database.IDatabase;
import org.openlca.core.model.Source;
import org.openlca.core.model.descriptors.RootDescriptor;
import org.openlca.core.services.DataSync;
import org.openlca.core.services.ServerConfig;
import org.openlca.ipc.RpcRequest;
import org.openlca.ipc.Tests;

import com.google.gson.JsonObject;

public class DataHandlerSyncTest {

	private final IDatabase db = Tests.getDb();
	private final String id = UUID.randomUUID().toString();
	private Sync sync;
	private DataHandler handler;

	@Before
	public void setup() {
		sync = new Sync();
		var config = ServerConfig.defaultOf(db)
			.withDataDir(DataDir.get())
			.get();
		handler = new DataHandler(new HandlerContext(null, config, null, sync));
	}

	@After
	public void tearDown() {
		db.delete(db.get(Source.class, id));
	}

	@Test
	public void testPut() {
		assertNull(handler.put(request(source("a"))).error);
		assertEquals(List.of(id), sync.saved);
		assertEquals("a", db.get(Source.class, id).name);
	}

	@Test
	public void testPutLocked() {
		handler.put(request(source("a")));
		sync.locked.add(id);
		var error = handler.put(request(source("b"))).error;
		assertEquals(409, error.code);
		assertEquals("a", db.get(Source.class, id).name);
	}

	@Test
	public void testDelete() {
		handler.put(request(source("a")));
		sync.locked.add(id);
		assertEquals(409, handler.delete(request(source("a"))).error.code);
		assertNotNull(db.get(Source.class, id));

		sync.locked.clear();
		assertNull(handler.delete(request(source("a"))).error);
		assertEquals(List.of(id), sync.deleted);
		assertNull(db.get(Source.class, id));
	}

	private JsonObject source(String name) {
		var obj = new JsonObject();
		obj.addProperty("@type", "Source");
		obj.addProperty("@id", id);
		obj.addProperty("name", name);
		return obj;
	}

	private RpcRequest request(JsonObject params) {
		var req = new RpcRequest();
		req.jsonrpc = "2.0";
		req.params = params;
		return req;
	}

	private static class Sync implements DataSync {

		final Set<String> locked = new HashSet<>();
		final List<String> saved = new ArrayList<>();
		final List<String> deleted = new ArrayList<>();

		@Override
		public String checkModifiable(RootDescriptor d) {
			return locked.contains(d.refId) ? "locked" : null;
		}

		@Override
		public void saved(RootDescriptor d) {
			saved.add(d.refId);
		}

		@Override
		public void deleted(RootDescriptor d) {
			deleted.add(d.refId);
		}
	}
}
