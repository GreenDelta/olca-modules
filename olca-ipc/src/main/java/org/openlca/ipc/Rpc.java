package org.openlca.ipc;

import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/// Marks a method of a handler as JSON-RPC method (see [RpcDispatcher]).
@Retention(RUNTIME)
@Target(METHOD)
public @interface Rpc {

	/// The name of the JSON-RPC method, e.g. `data/get`.
	String value();

	/// `true` if the method changes something: the database, files, or the
	/// state of the server. Such methods are rejected when the server runs in
	/// read-only mode.
	boolean writes() default false;

}
