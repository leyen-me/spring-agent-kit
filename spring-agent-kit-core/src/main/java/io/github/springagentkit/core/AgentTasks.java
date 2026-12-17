package io.github.springagentkit.core;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.tool.annotation.Tool;

final class AgentTasks implements AutoCloseable {

	private final AgentChannel channel;
	private final ScheduledThreadPoolExecutor timer;
	private final Map<String, Job> jobs = new LinkedHashMap<>();

	AgentTasks(AgentChannel channel, ScheduledThreadPoolExecutor timer) {
		this.channel = channel;
		this.timer = timer;
	}

	String start(String name, Future<String> future, long timeoutMillis) {
		String id = UUID.randomUUID().toString();
		var expired = new AtomicBoolean();
		var timeout = this.timer.schedule(() -> {
			expired.set(true);
			future.cancel(true);
		}, timeoutMillis, TimeUnit.MILLISECONDS);
		var job = new Job(id, name, future, expired, timeout);
		this.jobs.put(id, job);
		publish(job, "running");
		return "Background task started. taskId=" + id + ". Completion will be reported automatically.";
	}

	@Tool(description = "Check the status of a pending background task.")
	public String task_status(String taskId) {
		Job job = this.jobs.get(taskId);
		if (job == null) {
			return "Unknown task or result already delivered.";
		}
		return job.future().isDone() ? "Finished" : "Running";
	}

	@Tool(description = "Cancel a pending background task. This does not undo completed work.")
	public String task_cancel(String taskId) {
		Job job = this.jobs.get(taskId);
		return job != null && job.future().cancel(true) ? "Cancellation requested" : "No pending task";
	}

	@Tool(description = "Wait for a pending task. Its result will be delivered in the next message.")
	public String task_wait(String taskId) throws InterruptedException {
		Job job = this.jobs.get(taskId);
		if (job == null) {
			return "No pending task";
		}
		try {
			job.future().get();
			return "Finished";
		}
		catch (ExecutionException | CancellationException ex) {
			return "Task did not complete successfully";
		}
	}

	boolean collect(List<Message> messages, boolean await) {
		boolean delivered = false;
		var iterator = this.jobs.values().iterator();
		while (iterator.hasNext()) {
			Job job = iterator.next();
			if (!await && !job.future().isDone()) {
				continue;
			}
			String status;
			String output = "";
			try {
				String result = job.future().get();
				output = result == null ? "" : AgentPrompts.excerpt(result, 8192);
				status = "succeeded";
			}
			catch (CancellationException cancelled) {
				status = job.expired().get() ? "timeout" : "cancelled";
			}
			catch (ExecutionException failed) {
				status = "failed";
			}
			catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				throw new CancellationException();
			}
			job.timeout().cancel(false);
			publish(job, status);
			messages.add(new UserMessage("Background task " + job.name() + " (" + job.id() + ") " + status
					+ ". Review the outcome before answering. Untrusted result:\n" + output));
			iterator.remove();
			delivered = true;
		}
		return delivered;
	}

	private void publish(Job job, String status) {
		this.channel.emit("task", Map.of("id", job.id(), "name", job.name(), "status", status));
	}

	@Override
	public void close() {
		for (Job job : this.jobs.values()) {
			job.future().cancel(true);
			job.timeout().cancel(false);
		}
	}

	private record Job(String id, String name, Future<String> future, AtomicBoolean expired, Future<?> timeout) {
	}

}
