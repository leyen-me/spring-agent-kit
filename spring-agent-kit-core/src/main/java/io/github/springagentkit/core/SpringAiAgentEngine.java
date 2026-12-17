package io.github.springagentkit.core;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.MessageAggregator;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;

public final class SpringAiAgentEngine implements AgentEngine, AutoCloseable {

	private final Map<String, AgentDefinition> definitions = new LinkedHashMap<>();
	private final Map<String, ToolCallback> tools;
	private final Map<String, AgentSkill> skills;
	private final Map<String, ModelInfo> modelMetadata;
	private final ChatModel model;
	private final ToolPolicy policy;
	private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1, runnable -> {
		Thread thread = new Thread(runnable, "agent-kit-timeouts");
		thread.setDaemon(true);
		return thread;
	});
	private final ThreadPoolExecutor workers = new ThreadPoolExecutor(0, 16, 30, TimeUnit.SECONDS,
			new SynchronousQueue<>(), runnable -> {
				Thread thread = new Thread(runnable, "agent-kit-tool");
				thread.setDaemon(true);
				return thread;
			});

	public SpringAiAgentEngine(ChatModel model, List<AgentDefinition> agents, Map<String, ToolCallback> tools,
			Map<String, AgentSkill> skills, ToolPolicy policy) {
		this(model, agents, tools, skills, policy, Map.of());
	}

	public SpringAiAgentEngine(ChatModel model, List<AgentDefinition> agents, Map<String, ToolCallback> tools,
			Map<String, AgentSkill> skills, ToolPolicy policy, Map<String, ModelInfo> modelMetadata) {
		this.timer.setRemoveOnCancelPolicy(true);
		this.model = model;
		this.tools = Map.copyOf(tools);
		this.skills = Map.copyOf(skills);
		this.policy = policy;
		this.modelMetadata = modelMetadata == null ? Map.of() : Map.copyOf(modelMetadata);
		if (agents.isEmpty()) {
			throw new IllegalArgumentException("At least one agent is required");
		}
		for (AgentDefinition agent : agents) {
			if (this.definitions.putIfAbsent(agent.id(), agent) != null) {
				throw new IllegalArgumentException("Duplicate agent: " + agent.id());
			}
		}
		for (AgentDefinition agent : agents) {
			if (!tools.keySet().containsAll(agent.tools()) || !skills.keySet().containsAll(agent.skills())
					|| !this.definitions.keySet().containsAll(agent.delegates())) {
				throw new IllegalArgumentException("Unknown tool, skill or delegate on agent: " + agent.id());
			}
		}
	}

	@Override
	public List<AgentInfo> agents() {
		return this.definitions.values().stream().map(agent -> {
			String defaultModel = agent.models().isEmpty() ? configuredDefaultModel() : agent.models().get(0);
			Map<String, ModelInfo> metadata = new LinkedHashMap<>();
			for (String name : agent.models()) {
				if (name != null && !name.isBlank()) {
					metadata.put(name, modelInfo(name));
				}
			}
			if (defaultModel != null && !defaultModel.isBlank()) {
				metadata.putIfAbsent(defaultModel, modelInfo(defaultModel));
			}
			List<SkillInfo> skills = new ArrayList<>();
			for (String name : agent.skills()) {
				AgentSkill skill = this.skills.get(name);
				if (skill != null) {
					skills.add(new SkillInfo(name, skill.description()));
				}
			}
			return new AgentInfo(agent.id(), agent.name(), agent.models(), defaultModel, metadata, skills);
		}).toList();
	}

	private String configuredDefaultModel() {
		ChatOptions options = this.model.getOptions();
		String configured = options == null ? null : options.getModel();
		return configured == null ? "" : configured;
	}

	private ModelInfo modelInfo(String name) {
		if (name == null || name.isBlank()) {
			return ModelInfo.defaults("");
		}
		ModelInfo configured = this.modelMetadata.get(name);
		return configured != null ? configured : ModelInfo.defaults(name);
	}

	@Override
	public void run(AgentRun request, AgentChannel channel) {
		AgentDefinition agent = this.definitions.get(request.agentId());
		if (agent == null) {
			throw new IllegalArgumentException("Unknown agent");
		}
		String result = execute(request, channel, agent, new Budget(agent), true);
		channel.emit("final", Map.of("text", result));
	}

	private String execute(AgentRun run, AgentChannel channel, AgentDefinition agent, Budget budget, boolean main) {
		try (var tasks = new AgentTasks(channel, this.timer)) {
			return loop(run, channel, agent, budget, main, tasks);
		}
	}

	private String loop(AgentRun run, AgentChannel channel, AgentDefinition agent, Budget budget, boolean main,
			AgentTasks tasks) {
		String selected = selectModel(run, agent);
		ModelInfo info = modelInfo(selected == null ? "" : selected);
		String modelName = selected != null ? selected : configuredDefaultModel();
		List<Message> messages = AgentPrompts.messages(agent, run, this.skills);
		List<ToolCallback> actions = AgentActions.actions(channel, agent, this.skills, tasks, main ? (id, task) -> {
			AgentRun child = new AgentRun(id, null, run.userId(), run.sessionId(), List.of(), task, List.of());
			return execute(child, channel, this.definitions.get(id), budget, false);
		} : null);
		ToolExecutor executor = new ToolExecutor(agent, run, channel, this.policy, this.workers, tasks, actions, this.tools);
		int currentUser = messages.size() - 1;
		Budget local = main ? budget : new Budget(agent);
		for (int step = 0; step < agent.maxSteps(); step++) {
			long remaining = Math.min(budget.remaining(channel), local.remaining(channel));
			if (--budget.steps < 0) {
				break;
			}
			ChatOptions defaults = this.model.getOptions();
			ToolCallingChatOptions.Builder<?> options = defaults instanceof ToolCallingChatOptions toolDefaults
					? toolDefaults.mutate() : ToolCallingChatOptions.builder();
			options.toolCallbacks(executor.callbacks());
			if (selected != null) {
				options.model(selected);
			}
			options.maxTokens(info.outputLength());
			applyReasoning(options, run.reasoningLevel(), modelName, optionString(defaults, "getBaseUrl"), defaults);
			if (main) {
				String steer = channel.pollSteer();
				if (steer != null && !steer.isBlank()) {
					messages.add(new UserMessage(steer));
				}
			}
			tasks.collect(messages, false);
			currentUser = AgentPrompts.compact(messages, currentUser, agent.contextChars(), channel);
			Prompt prompt = new Prompt(List.copyOf(messages), options.build());
			ChatResponse response = stream(prompt, channel, main, remaining);
			AssistantMessage reply = response.getResult().getOutput();
			Usage usage = response.getMetadata().getUsage();
			int consumed = usage.getTotalTokens() == null ? 0 : usage.getTotalTokens();
			if (consumed <= 0) {
				consumed = Math.max(1, (prompt.getContents().length() + (reply.getText() == null ? 0 : reply.getText().length())) / 3);
			}
			budget.tokens -= consumed;
			if (!main) {
				local.tokens -= consumed;
			}
			if (!reply.hasToolCalls()) {
				if (tasks.collect(messages, true)) {
					continue;
				}
				return reply.getText();
			}
			if (step + 1 >= agent.maxSteps() || budget.steps <= 0) {
				throw new IllegalStateException("No remaining step to review tool results");
			}
			if (reply.getToolCalls().size() > 16) {
				throw new IllegalStateException("Too many tool calls");
			}
			messages.add(reply);
			List<ToolResponseMessage.ToolResponse> results = new ArrayList<>();
			for (var call : reply.getToolCalls()) {
				results.add(executor.execute(call, () -> Math.min(budget.remaining(channel), local.remaining(channel))));
			}
			messages.add(ToolResponseMessage.builder().responses(results).build());
		}
		throw new IllegalStateException("Agent step limit exceeded");
	}

	private String selectModel(AgentRun run, AgentDefinition agent) {
		String requested = run.model() == null ? "" : run.model();
		if (!agent.models().isEmpty()) {
			if (requested.isBlank()) {
				return agent.models().get(0);
			}
			if (!agent.models().contains(requested)) {
				throw new IllegalArgumentException("Unknown model");
			}
			return requested;
		}
		String configured = configuredDefaultModel();
		if (requested.isBlank()) {
			return configured.isBlank() ? null : configured;
		}
		if (configured.isBlank() || !configured.equals(requested)) {
			throw new IllegalArgumentException("Unknown model");
		}
		return configured;
	}

	private static void applyReasoning(ToolCallingChatOptions.Builder<?> options, String reasoningLevel,
			String modelName, String baseUrl, ChatOptions defaults) {
		String level = reasoningLevel == null || reasoningLevel.isBlank() ? ModelInfo.REASONING_NONE : reasoningLevel;
		boolean enabled = !ModelInfo.REASONING_NONE.equals(level);
		boolean deepSeek = isDeepSeek(modelName, baseUrl);
		if (deepSeek) {
			Map<String, Object> extraBody = existingExtraBody(defaults, options);
			Map<String, Object> thinking = new LinkedHashMap<>();
			if (extraBody.get("thinking") instanceof Map<?, ?> current) {
				for (Map.Entry<?, ?> entry : current.entrySet()) {
					if (entry.getKey() instanceof String key) {
						thinking.put(key, entry.getValue());
					}
				}
			}
			thinking.put("type", enabled ? "enabled" : "disabled");
			extraBody.put("thinking", thinking);
			Method extraBodyMethod = findMethod(options, "extraBody", Map.class);
			if (extraBodyMethod != null) {
				invoke(extraBodyMethod, options, extraBody);
			}
		}
		if (enabled) {
			Method effort = findMethod(options, "reasoningEffort", String.class);
			if (effort == null) {
				throw new IllegalStateException("Selected model does not support reasoning effort");
			}
			invoke(effort, options, deepSeek ? deepSeekEffort(level) : level);
		}
		else if (deepSeek) {
			Method effort = findMethod(options, "reasoningEffort", String.class);
			if (effort != null) {
				invoke(effort, options, null);
			}
		}
		Method replay = findMethod(options, "replayReasoningContent", boolean.class);
		if (replay == null) {
			replay = findMethod(options, "replayReasoningContent", Boolean.class);
		}
		if (replay != null) {
			invoke(replay, options, enabled);
		}
	}

	private static boolean isDeepSeek(String modelName, String baseUrl) {
		if (modelName != null && modelName.toLowerCase(Locale.ROOT).contains("deepseek")) {
			return true;
		}
		if (baseUrl == null || baseUrl.isBlank()) {
			return false;
		}
		try {
			String host = new URI(baseUrl).getHost();
			if (host != null && host.toLowerCase(Locale.ROOT).contains("deepseek.com")) {
				return true;
			}
		}
		catch (URISyntaxException ex) {
			if (baseUrl.toLowerCase(Locale.ROOT).contains("deepseek.com")) {
				return true;
			}
		}
		return false;
	}

	private static String deepSeekEffort(String level) {
		return switch (level) {
			case "minimal", "low" -> "low";
			case "max" -> "max";
			default -> "high";
		};
	}

	private static String optionString(ChatOptions options, String getterName) {
		if (options == null) {
			return null;
		}
		Method getter = findMethod(options, getterName);
		if (getter == null) {
			return null;
		}
		Object value = invokeResult(getter, options);
		return value instanceof String text ? text : null;
	}

	private static Map<String, Object> existingExtraBody(ChatOptions defaults,
			ToolCallingChatOptions.Builder<?> options) {
		Object existing = null;
		if (defaults != null) {
			Method getter = findMethod(defaults, "getExtraBody");
			if (getter != null) {
				existing = invokeResult(getter, defaults);
			}
		}
		if (!(existing instanceof Map<?, ?>)) {
			Field field = findField(options.getClass(), "extraBody");
			if (field != null) {
				try {
					existing = field.get(options);
				}
				catch (IllegalAccessException ignored) {
					existing = null;
				}
			}
		}
		Map<String, Object> result = new LinkedHashMap<>();
		if (existing instanceof Map<?, ?> map) {
			for (Map.Entry<?, ?> entry : map.entrySet()) {
				if (entry.getKey() instanceof String key) {
					result.put(key, entry.getValue());
				}
			}
		}
		return result;
	}

	private static Field findField(Class<?> type, String name) {
		for (Class<?> current = type; current != null; current = current.getSuperclass()) {
			try {
				Field field = current.getDeclaredField(name);
				field.trySetAccessible();
				return field;
			}
			catch (NoSuchFieldException ignored) {
				// Search parent classes.
			}
		}
		return null;
	}

	private static Method findMethod(Object target, String name, Class<?>... parameterTypes) {
		try {
			Method method = target.getClass().getMethod(name, parameterTypes);
			method.trySetAccessible();
			return method;
		}
		catch (NoSuchMethodException ex) {
			return null;
		}
	}

	private static Object invokeResult(Method method, Object target) {
		try {
			return method.invoke(target);
		}
		catch (InvocationTargetException ex) {
			throw new IllegalStateException("Failed to read model options", ex.getCause());
		}
		catch (IllegalAccessException ex) {
			throw new IllegalStateException("Failed to read model options", ex);
		}
	}

	private static void invoke(Method method, Object target, Object argument) {
		try {
			method.invoke(target, new Object[] { argument });
		}
		catch (InvocationTargetException ex) {
			throw new IllegalStateException("Failed to apply model options", ex.getCause());
		}
		catch (IllegalAccessException ex) {
			throw new IllegalStateException("Failed to apply model options", ex);
		}
	}

	private ChatResponse stream(Prompt prompt, AgentChannel channel, boolean main, long timeout) {
		AtomicReference<ChatResponse> aggregated = new AtomicReference<>();
		long cacheRead = 0;
		long cacheWrite = 0;
		int length = 0;
		int reasoningLength = 0;
		var stream = this.model.stream(prompt).onErrorMap(error -> new IllegalStateException("Model stream failed"));
		var flux = new MessageAggregator().aggregate(stream, aggregated::set);
		long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);
		try (var chunks = flux.timeout(Duration.ofMillis(timeout)).toStream(1)) {
			var iterator = chunks.iterator();
			while (iterator.hasNext()) {
				if (channel.cancelled() || System.nanoTime() >= deadline) {
					throw new CancellationException();
				}
				ChatResponse chunk = iterator.next();
				Usage usage = chunk.getMetadata().getUsage();
				cacheRead = Math.max(cacheRead, count(usage.getCacheReadInputTokens()));
				cacheWrite = Math.max(cacheWrite, count(usage.getCacheWriteInputTokens()));
				AssistantMessage output = chunk.getResult() == null ? null : chunk.getResult().getOutput();
				if (output == null) {
					continue;
				}
				String text = output.getText();
				if (text != null && !text.isEmpty()) {
					length += text.length();
					if (length > 1000000) {
						throw new IllegalStateException("Agent response too large");
					}
					if (main) {
						channel.emit("delta", Map.of("text", text));
					}
				}
				if (main) {
					List<ReasoningPart> reasoning = output.getReasoning();
					if (reasoning != null) {
						for (ReasoningPart part : reasoning) {
							String reasoningText = part == null ? null : part.text();
							if (reasoningText != null && !reasoningText.isEmpty()) {
								reasoningLength += reasoningText.length();
								if (reasoningLength > 1000000) {
									throw new IllegalStateException("Agent reasoning too large");
								}
								channel.emit("reasoning", Map.of("text", reasoningText));
							}
						}
					}
				}
			}
		}
		ChatResponse result = aggregated.get();
		if (result == null || result.getResult() == null || !result.hasToolCalls() && length == 0) {
			throw new IllegalStateException("Empty model response");
		}
		Usage usage = result.getMetadata().getUsage();
		channel.emit("usage", Map.of("input", count(usage.getPromptTokens()), "output", count(usage.getCompletionTokens()),
				"cacheRead", cacheRead, "cacheWrite", cacheWrite));
		return result;
	}

	private static long count(Number value) {
		return value == null ? 0 : value.longValue();
	}

	@Override
	public void close() {
		this.timer.shutdownNow();
		this.workers.shutdownNow();
	}

	private static final class Budget {

		private final long deadline;
		private int steps;
		private int tokens;

		Budget(AgentDefinition agent) {
			this.deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(agent.timeoutSeconds());
			this.steps = agent.maxSteps();
			this.tokens = agent.maxTokens();
		}

		long remaining(AgentChannel channel) {
			if (channel.cancelled() || Thread.currentThread().isInterrupted()) {
				throw new CancellationException();
			}
			long millis = TimeUnit.NANOSECONDS.toMillis(this.deadline - System.nanoTime());
			if (millis <= 0 || this.tokens <= 0) {
				throw new IllegalStateException("Agent budget exhausted");
			}
			return millis;
		}

	}

}
