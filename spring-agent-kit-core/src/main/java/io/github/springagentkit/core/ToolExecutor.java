package io.github.springagentkit.core;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static io.github.springagentkit.core.ToolPolicy.Decision;

final class ToolExecutor {

	private static final JsonMapper JSON = JsonMapper.builder()
			.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
			.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
			.build();

	private final Map<String, ToolCallback> callbacks = new LinkedHashMap<>();
	private final Set<String> builtins = new HashSet<>();
	private final Set<String> denied = new HashSet<>();
	private final AgentChannel channel;
	private final AgentDefinition agent;
	private final AgentRun run;
	private final ToolPolicy policy;
	private final ExecutorService workers;
	private final AgentTasks tasks;

	ToolExecutor(AgentDefinition agent, AgentRun run, AgentChannel channel, ToolPolicy policy, ExecutorService workers,
			AgentTasks tasks, List<ToolCallback> actions, Map<String, ToolCallback> tools) {
		this.agent = agent;
		this.run = run;
		this.channel = channel;
		this.policy = policy;
		this.workers = workers;
		this.tasks = tasks;
		for (ToolCallback action : actions) {
			this.callbacks.put(action.getToolDefinition().name(), action);
		}
		this.builtins.addAll(this.callbacks.keySet());
		for (String name : agent.tools()) {
			if (this.callbacks.putIfAbsent(name, tools.get(name)) != null) {
				throw new IllegalArgumentException("Duplicate tool: " + name);
			}
		}
	}

	List<ToolCallback> callbacks() {
		return this.callbacks.entrySet().stream().filter(e -> !this.denied.contains(e.getKey()))
				.sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue).toList();
	}

	ToolResponse execute(ToolCall call, LongSupplier timeLeft) {
		String name = call.name();
		ToolCallback tool = this.callbacks.get(name);
		if (tool == null || this.denied.contains(name)) {
			return result(call, "denied", "Not available. Do not retry.");
		}
		if (!validArguments(call.arguments())) {
			return result(call, "failed", "Expected a JSON object of at most 65536 characters.");
		}
		if (!permitted(call, tool)) {
			this.denied.add(name);
			return result(call, "denied", "Denied. Do not retry.");
		}
		long remainingMillis = timeLeft.getAsLong();
		status(call, "running");
		try {
			String output = this.builtins.contains(name) ? tool.call(call.arguments()) : invoke(tool, call, remainingMillis);
			return result(call, "succeeded", AgentPrompts.excerpt(output == null ? "" : output,
					Math.min(32000, this.agent.contextChars() / 3)));
		}
		catch (TimeoutException timeout) {
			this.denied.add(name);
			return result(call, "timeout", "Timed out. Outcome unknown. Do not retry.");
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new CancellationException();
		}
		catch (ExecutionException | RuntimeException failure) {
			if (this.channel.cancelled() || Thread.currentThread().isInterrupted() || failure instanceof CancellationException) {
				throw new CancellationException();
			}
			this.denied.add(name);
			return result(call, "failed", "Tool failed. Do not retry.");
		}
	}

	private static boolean validArguments(String arguments) {
		if (arguments == null || arguments.isBlank() || arguments.length() > 65536) {
			return false;
		}
		try {
			return JSON.readTree(arguments).isObject();
		}
		catch (JacksonException malformed) {
			return false;
		}
	}

	private boolean permitted(ToolCall call, ToolCallback tool) {
		String name = call.name();
		Decision configured = this.agent.permissions().get(name);
		Decision dynamic = this.policy == null ? null : this.policy.decide(this.run, name, call.arguments());
		if (configured == Decision.DENY || dynamic == Decision.DENY || this.policy != null && dynamic == null) {
			return false;
		}
		boolean ask = configured == Decision.ASK || dynamic == Decision.ASK || tool.getToolMetadata().requiresConfirmation()
				|| (configured == null && dynamic == null && !this.builtins.contains(name));
		return !ask || "allow".equals(this.channel.ask("permission", Map.of("name", name, "arguments", call.arguments())));
	}

	private String invoke(ToolCallback tool, ToolCall call, long remainingMillis) throws InterruptedException,
			ExecutionException, TimeoutException {
		ToolContext context = new ToolContext(Map.of("userId", this.run.userId(), "sessionId", this.run.sessionId(),
				"agentId", this.agent.id(), "attachments", this.run.attachments()));
		var future = this.workers.submit(() -> tool.call(call.arguments(), context));
		long timeout = Math.min(remainingMillis, this.agent.toolTimeoutSeconds() * 1000L);
		if (this.agent.backgroundTools().contains(call.name())) {
			return this.tasks.start(call.name(), future, timeout);
		}
		try {
			return future.get(timeout, TimeUnit.MILLISECONDS);
		}
		finally {
			future.cancel(true);
		}
	}

	private ToolResponse result(ToolCall call, String status, String output) {
		emitTool(call, status, output == null ? "" : output);
		return new ToolResponse(call.id(), call.name(), output);
	}

	private void status(ToolCall call, String status) {
		emitTool(call, status, null);
	}

	private void emitTool(ToolCall call, String status, String result) {
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("id", call.id());
		data.put("name", call.name());
		data.put("status", status);
		data.put("arguments", call.arguments() == null ? "" : call.arguments());
		if (result != null) {
			data.put("result", result);
		}
		this.channel.emit("tool", data);
	}

}
