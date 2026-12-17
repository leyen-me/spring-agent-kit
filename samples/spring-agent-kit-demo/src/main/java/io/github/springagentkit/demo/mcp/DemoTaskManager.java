package io.github.springagentkit.demo.mcp;

import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory, thread-safe job manager used by the demo MCP server. Jobs are
 * intentionally ephemeral: they live only in this process and disappear on
 * restart.
 */
final class DemoTaskManager implements AutoCloseable {

	static final int MAX_JOBS = 128;

	private static final long MAX_DURATION_MILLIS = 120_000L;

	private static final int MAX_LABEL_LENGTH = 100;

	enum State {
		RUNNING, SUCCEEDED, CANCELLED, FAILED;

		String wire() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	enum CancelStatus {
		REQUESTED, ALREADY_FINISHED, UNKNOWN
	}

	record TaskInfo(String id, String state, int progress, String label, long elapsedMillis, long remainingMillis,
			String result) {
	}

	record CancelResult(CancelStatus status, TaskInfo task) {
	}

	private final Map<String, Job> jobs = new LinkedHashMap<>();

	private final ExecutorService workers;

	private boolean closed;

	DemoTaskManager() {
		AtomicInteger counter = new AtomicInteger();
		this.workers = Executors.newFixedThreadPool(4, runnable -> {
			Thread thread = new Thread(runnable, "demo-mcp-task-" + counter.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		});
	}

	synchronized TaskInfo submit(Duration duration, String label) {
		if (this.closed) {
			throw new IllegalStateException("Task manager is closed");
		}
		if (duration == null || duration.isZero() || duration.isNegative()
				|| duration.toMillis() > MAX_DURATION_MILLIS) {
			throw new IllegalArgumentException("Task duration must be between 0 and " + MAX_DURATION_MILLIS + "ms");
		}
		String normalizedLabel = label == null || label.isBlank() ? "demo-task" : label.strip();
		if (normalizedLabel.length() > MAX_LABEL_LENGTH) {
			throw new IllegalArgumentException("label must be at most " + MAX_LABEL_LENGTH + " characters");
		}
		pruneLocked();
		if (this.jobs.size() >= MAX_JOBS) {
			throw new IllegalStateException("Task capacity reached; retry after running tasks finish");
		}
		Job job = new Job(UUID.randomUUID().toString(), normalizedLabel, Math.max(1, duration.toMillis()));
		this.jobs.put(job.id, job);
		try {
			job.future = this.workers.submit(() -> run(job));
		}
		catch (RuntimeException ex) {
			this.jobs.remove(job.id);
			throw new IllegalStateException("Unable to start background task", ex);
		}
		return snapshot(job);
	}

	synchronized TaskInfo status(String id) {
		Job job = this.jobs.get(id);
		return job == null ? unknown(id) : snapshot(job);
	}

	synchronized TaskInfo waitFor(String id, Duration timeout) throws InterruptedException {
		long waitNanos = timeout == null ? 0 : Math.max(0, timeout.toNanos());
		long deadline = System.nanoTime() + waitNanos;
		Job job = this.jobs.get(id);
		if (job == null) {
			return unknown(id);
		}
		while (job.state == State.RUNNING) {
			long remaining = deadline - System.nanoTime();
			if (remaining <= 0) {
				break;
			}
			TimeUnit.NANOSECONDS.timedWait(this, remaining);
		}
		return snapshot(job);
	}

	synchronized CancelResult cancel(String id) {
		Job job = this.jobs.get(id);
		if (job == null) {
			return new CancelResult(CancelStatus.UNKNOWN, unknown(id));
		}
		if (job.state != State.RUNNING) {
			return new CancelResult(CancelStatus.ALREADY_FINISHED, snapshot(job));
		}
		job.state = State.CANCELLED;
		job.finishedAtNanos = System.nanoTime();
		job.elapsedMillis = elapsed(job);
		if (job.future != null) {
			job.future.cancel(true);
		}
		notifyAll();
		pruneLocked();
		return new CancelResult(CancelStatus.REQUESTED, snapshot(job));
	}

	synchronized int jobCount() {
		return this.jobs.size();
	}

	private void run(Job job) {
		try {
			long durationNanos = TimeUnit.MILLISECONDS.toNanos(job.durationMillis);
			long start = System.nanoTime();
			while (true) {
				if (!markProgress(job, start, durationNanos)) {
					return;
				}
				long elapsed = System.nanoTime() - start;
				long remainingNanos = durationNanos - elapsed;
				if (remainingNanos <= 0) {
					failIfInterrupted(job);
					complete(job);
					return;
				}
				long sleepMillis = Math.max(1, Math.min(40, TimeUnit.NANOSECONDS.toMillis(remainingNanos)));
				Thread.sleep(sleepMillis);
			}
		}
		catch (InterruptedException ex) {
			Thread.interrupted();
			finishCancelled(job);
		}
		catch (RuntimeException ex) {
			fail(job);
		}
	}

	private synchronized boolean markProgress(Job job, long start, long durationNanos) {
		if (job.state != State.RUNNING) {
			return false;
		}
		long elapsed = System.nanoTime() - start;
		job.progress = (int) Math.max(0, Math.min(99, elapsed * 100 / durationNanos));
		return true;
	}

	private void failIfInterrupted(Job job) {
		if (Thread.currentThread().isInterrupted()) {
			finishCancelled(job);
		}
	}

	private synchronized void complete(Job job) {
		if (job.state != State.RUNNING) {
			return;
		}
		job.state = State.SUCCEEDED;
		job.progress = 100;
		job.finishedAtNanos = System.nanoTime();
		job.elapsedMillis = elapsed(job);
		job.result = "Task " + job.id + " (" + job.label + ") completed after "
				+ formatSeconds(job.elapsedMillis) + "s. Result: simulated work for '" + job.label + "' finished.";
		notifyAll();
		pruneLocked();
	}

	private synchronized void finishCancelled(Job job) {
		if (job.state != State.RUNNING) {
			return;
		}
		job.state = State.CANCELLED;
		job.finishedAtNanos = System.nanoTime();
		job.elapsedMillis = elapsed(job);
		notifyAll();
		pruneLocked();
	}

	private synchronized void fail(Job job) {
		if (job.state != State.RUNNING) {
			return;
		}
		job.state = State.FAILED;
		job.finishedAtNanos = System.nanoTime();
		job.elapsedMillis = elapsed(job);
		job.result = "Task " + job.id + " (" + job.label + ") failed.";
		notifyAll();
		pruneLocked();
	}

	private void pruneLocked() {
		if (this.jobs.size() <= MAX_JOBS) {
			return;
		}
		Iterator<Map.Entry<String, Job>> iterator = this.jobs.entrySet().iterator();
		while (this.jobs.size() > MAX_JOBS && iterator.hasNext()) {
			if (iterator.next().getValue().state != State.RUNNING) {
				iterator.remove();
			}
		}
	}

	private TaskInfo snapshot(Job job) {
		long elapsedMillis = job.state == State.RUNNING ? elapsed(job) : job.elapsedMillis;
		long remainingMillis = job.state == State.RUNNING ? Math.max(0, job.durationMillis - elapsedMillis) : 0;
		return new TaskInfo(job.id, job.state.wire(), job.progress, job.label, elapsedMillis, remainingMillis,
				job.result);
	}

	private static TaskInfo unknown(String id) {
		return new TaskInfo(id, "unknown", 0, "", 0, 0, "");
	}

	private static long elapsed(Job job) {
		return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - job.startedAtNanos);
	}

	static String formatSeconds(long millis) {
		return String.format(Locale.ROOT, "%.1f", millis / 1000.0);
	}

	@Override
	public synchronized void close() {
		if (this.closed) {
			return;
		}
		this.closed = true;
		long now = System.nanoTime();
		for (Job job : this.jobs.values()) {
			if (job.state == State.RUNNING) {
				job.state = State.CANCELLED;
				job.finishedAtNanos = now;
				job.elapsedMillis = elapsed(job);
				if (job.future != null) {
					job.future.cancel(true);
				}
			}
		}
		notifyAll();
		this.workers.shutdownNow();
	}

	private static final class Job {

		private final String id;

		private final String label;

		private final long durationMillis;

		private final long startedAtNanos = System.nanoTime();

		private volatile State state = State.RUNNING;

		private volatile int progress;

		private volatile long finishedAtNanos;

		private volatile long elapsedMillis;

		private volatile String result = "";

		private Future<?> future;

		private Job(String id, String label, long durationMillis) {
			this.id = id;
			this.label = label;
			this.durationMillis = durationMillis;
		}

	}

}
