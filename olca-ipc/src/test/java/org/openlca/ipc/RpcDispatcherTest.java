package org.openlca.ipc;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class RpcDispatcherTest {

	public static class Handler {

		@Rpc("test/get")
		public RpcResponse get(RpcRequest req) {
			return Responses.ok(req);
		}

		@Rpc(value = "test/put", writes = true)
		public RpcResponse put(RpcRequest req) {
			return Responses.ok(req);
		}

		@Rpc("test/fail")
		public RpcResponse fail(RpcRequest req) {
			throw new IllegalStateException("something went wrong");
		}
	}

	@Test
	public void testReadWrite() {
		var dispatcher = new RpcDispatcher();
		dispatcher.register(new Handler());
		assertEquals(
			List.of("test/fail", "test/get", "test/put"), dispatcher.methods());
		assertNull(dispatcher.dispatch(request("test/get")).error);
		assertNull(dispatcher.dispatch(request("test/put")).error);
	}

	@Test
	public void testReadOnly() {
		var dispatcher = new RpcDispatcher(true);
		dispatcher.register(new Handler());
		assertEquals(List.of("test/fail", "test/get"), dispatcher.methods());
		assertNull(dispatcher.dispatch(request("test/get")).error);
		assertEquals(403, dispatcher.dispatch(request("test/put")).error.code);
	}

	@Test
	public void testErrorMessageOfFailedMethod() {
		var dispatcher = new RpcDispatcher();
		dispatcher.register(new Handler());
		var error = dispatcher.dispatch(request("test/fail")).error;
		assertEquals(500, error.code);
		assertTrue(error.message.contains("something went wrong"));
	}

	@Test
	public void testListener() {
		var dispatcher = new RpcDispatcher(true);
		dispatcher.register(new Handler());
		var events = new ArrayList<RpcCallEvent>();
		dispatcher.addListener(events::add);
		dispatcher.dispatch(request("test/get"));
		dispatcher.dispatch(request("test/put"));
		assertEquals(2, events.size());
		assertEquals("test/get", events.get(0).method());
		assertFalse(events.get(0).isError());
		assertEquals("test/put", events.get(1).method());
		assertTrue(events.get(1).isError());
	}

	private RpcRequest request(String method) {
		var req = new RpcRequest();
		req.jsonrpc = "2.0";
		req.method = method;
		return req;
	}
}
