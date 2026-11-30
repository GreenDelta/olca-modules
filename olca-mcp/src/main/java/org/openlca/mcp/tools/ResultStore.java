package org.openlca.mcp.tools;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.openlca.core.database.IDatabase;
import org.openlca.core.library.reader.LibReaderRegistry;
import org.openlca.core.model.CalculationSetup;
import org.openlca.core.results.LcaResult;
import org.openlca.core.services.CalculationQueue;
import org.openlca.core.services.Response;
import org.openlca.core.services.ResultState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Manages the calculation results of an MCP server. Agents often forget to
/// dispose results, and results of large systems can use a lot of memory; thus
/// results are also disposed automatically:
///
/// - when they were not accessed for [#idleTimeout()],
/// - when more than [#maxResults()] results are open, the least recently used
///   result is disposed when a new calculation is started,
/// - when the store is closed, i.e. when the server is stopped.
///
/// The calculations run in a [CalculationQueue], like in the IPC server. We do
/// not use the timeout of the queue but track the accesses of the agents here,
/// as listing the results should not count as an access.
public final class ResultStore implements AutoCloseable {

	public static final int DEFAULT_MAX_RESULTS = 5;
	public static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofMinutes(30);

	private final Logger log = LoggerFactory.getLogger(getClass());
	private final IDatabase db;
	private final CalculationQueue queue;
	private final int maxResults;
	private final Duration idleTimeout;
	private final Map<String, Info> infos = new LinkedHashMap<>();
	private ScheduledExecutorService sweeper;
	private boolean closed;

	/// Information about an open result.
	///
	/// @param id         the ID of the result
	/// @param setup      the calculation setup
	/// @param created    the creation time in milliseconds
	/// @param lastAccess the time of the last access in milliseconds
	public record Info(
		String id, CalculationSetup setup, long created, long lastAccess) {

		private Info touch() {
			return new Info(id, setup, created, System.currentTimeMillis());
		}
	}

	public ResultStore(IDatabase db, LibReaderRegistry libraries) {
		this(db, libraries, DEFAULT_MAX_RESULTS, DEFAULT_IDLE_TIMEOUT);
	}

	public ResultStore(
		IDatabase db, LibReaderRegistry libraries,
		int maxResults, Duration idleTimeout
	) {
		this.db = db;
		this.queue = new CalculationQueue(db, 1).withLibraries(libraries);
		this.maxResults = Math.max(1, maxResults);
		this.idleTimeout = idleTimeout != null
			? idleTimeout
			: DEFAULT_IDLE_TIMEOUT;
	}

	public IDatabase db() {
		return db;
	}

	public int maxResults() {
		return maxResults;
	}

	public Duration idleTimeout() {
		return idleTimeout;
	}

	/// Schedules a calculation of the given setup and returns its info. If
	/// the maximum number of results is reached, the least recently used
	/// result is disposed first.
	public synchronized Info calculate(CalculationSetup setup) {
		if (closed)
			throw new IllegalStateException("the result store is closed");
		// the map is ordered by access, the first entry is the least recently
		// used one; we do not compare time stamps, as several accesses can
		// happen in the same millisecond
		while (infos.size() >= maxResults) {
			var lru = infos.keySet().iterator().next();
			log.info("dispose least recently used result {}", lru);
			disposeQuietly(lru);
		}
		startSweeper();
		var state = queue.schedule(setup);
		var now = System.currentTimeMillis();
		var info = new Info(state.id(), setup, now, now);
		infos.put(info.id(), info);
		return info;
	}

	/// Returns the info of the result with the given ID and marks the result
	/// as accessed.
	public synchronized Optional<Info> touch(String id) {
		// remove and put the info, so that it moves to the end of the map
		var info = infos.remove(id);
		if (info == null)
			return Optional.empty();
		var next = info.touch();
		infos.put(id, next);
		return Optional.of(next);
	}

	/// Returns the infos of the open results, the least recently used result
	/// first, without marking them as accessed.
	public synchronized List<Info> list() {
		return new ArrayList<>(infos.values());
	}

	/// Returns the state of the result with the given ID. The state is empty
	/// if the result does not exist (anymore).
	public ResultState state(String id) {
		if (touch(id).isEmpty())
			return ResultState.empty(id);
		return queue.get(id);
	}

	/// Waits until the calculation of the given result is finished or the
	/// given time is over and returns the last state. While waiting, the
	/// progress is reported to the client.
	public ResultState await(String id, Duration maxWait, ToolCall call) {
		long start = System.currentTimeMillis();
		long deadline = start + Math.max(0, maxWait.toMillis());
		long lastReport = start;
		while (true) {
			var state = state(id);
			if (!(state instanceof ResultState.Scheduled))
				return state;
			long now = System.currentTimeMillis();
			if (now >= deadline)
				return state;
			if (call != null && now - lastReport >= 1000) {
				lastReport = now;
				long secs = (now - start) / 1000;
				call.progress(secs, null, "calculating ... " + secs + " s");
			}
			try {
				Thread.sleep(100);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return state;
			}
		}
	}

	/// Applies the given function on the result with the given ID if the
	/// result is ready. The result must be only accessed in this function.
	public <T> Response<T> withResult(
		String id, Function<LcaResult, Response<T>> fn
	) {
		return switch (state(id)) {
			case ResultState.Ready ready -> ready.withResult(fn);
			case ResultState.Scheduled _ -> Response.error(
				"the calculation of result " + id + " is still running");
			case ResultState.Failed failed -> Response.error(failed.error());
			case ResultState.Empty _ -> Response.error(
				"no result with ID " + id + "; it was disposed or never existed");
		};
	}

	/// Disposes the result with the given ID. Returns `false` if there was no
	/// such result.
	public synchronized boolean dispose(String id) {
		if (!infos.containsKey(id))
			return false;
		disposeQuietly(id);
		return true;
	}

	private void disposeQuietly(String id) {
		infos.remove(id);
		try {
			queue.dispose(id);
		} catch (Exception e) {
			log.error("failed to dispose result {}", id, e);
		}
	}

	/// Disposes all results that were not accessed for the idle timeout.
	synchronized void sweep() {
		long limit = System.currentTimeMillis() - idleTimeout.toMillis();
		var idle = infos.values().stream()
			.filter(info -> info.lastAccess() < limit)
			.map(Info::id)
			.toList();
		for (var id : idle) {
			log.info("dispose idle result {}", id);
			disposeQuietly(id);
		}
	}

	private void startSweeper() {
		if (sweeper != null)
			return;
		sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
			var t = new Thread(r, "olca-mcp-result-sweeper");
			t.setDaemon(true);
			return t;
		});
		long period = Math.max(1000, Math.min(60_000, idleTimeout.toMillis() / 2));
		sweeper.scheduleAtFixedRate(
			this::sweep, period, period, TimeUnit.MILLISECONDS);
	}

	/// Disposes all results and stops the calculation threads. A running
	/// calculation cannot be interrupted; we wait a bit for it, so that the
	/// caller can then safely dispose resources like library readers.
	@Override
	public synchronized void close() {
		if (closed)
			return;
		closed = true;
		if (sweeper != null) {
			sweeper.shutdownNow();
		}
		for (var id : List.copyOf(infos.keySet())) {
			disposeQuietly(id);
		}
		try {
			var threads = queue.shutdown();
			if (!threads.awaitTermination(10, TimeUnit.SECONDS)) {
				log.warn("a calculation is still running after closing the store");
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
}
