package io.github.springagentkit.core;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;

final class AgentActions {

	private final AgentChannel channel;

	private AgentActions(AgentChannel channel) {
		this.channel = channel;
	}

	static List<ToolCallback> actions(AgentChannel channel, AgentDefinition agent, Map<String, AgentSkill> skills,
			AgentTasks tasks, BiFunction<String, String, String> delegate) {
		List<Object> actions = new ArrayList<>();
		actions.add(new AgentActions(channel));
		if (!agent.backgroundTools().isEmpty()) {
			actions.add(tasks);
		}
		if (!agent.skills().isEmpty()) {
			actions.add(new SkillLoader(agent.skills(), skills));
		}
		if (delegate != null && !agent.delegates().isEmpty()) {
			actions.add(new Delegate(agent.delegates(), delegate));
		}
		return Arrays.asList(MethodToolCallbackProvider.builder().toolObjects(actions.toArray()).build().getToolCallbacks());
	}

	@Tool(description = "Ask the user a question and wait for a reply. Provide options when appropriate.")
	public String ask_question(String question, @ToolParam(required = false) List<String> options) {
		if (question == null || question.isBlank() || question.length() > 4000
				|| options != null && (options.size() > 16 || options.stream().anyMatch(s -> s == null || s.length() > 512))) {
			throw new IllegalArgumentException("Invalid question");
		}
		return this.channel.ask("question", Map.of("question", question, "options", options == null ? List.of() : options));
	}

	@Tool(description = "Show or update the user-visible plan as a Markdown checklist with task statuses.")
	public String todo_write(String text) {
		if (text == null || text.isBlank() || text.length() > 8000) {
			throw new IllegalArgumentException("Invalid plan");
		}
		this.channel.emit("plan", Map.of("text", text));
		return "Updated";
	}

	@Tool(description = "Get the current UTC time.")
	public String current_time() {
		return Instant.now().toString();
	}

	private record SkillLoader(List<String> allowed, Map<String, AgentSkill> skills) {

		@Tool(description = "Load instructions for a skill by its exact name. Optionally read a named references/ or templates/ text file.")
		public String load_skill(String name, @ToolParam(required = false) String reference) throws IOException {
			if (!this.allowed.contains(name)) {
				throw new IllegalArgumentException("Unknown skill");
			}
			return this.skills.get(name).load(reference);
		}

	}

	private record Delegate(List<String> allowed, BiFunction<String, String, String> run) {

		@Tool(description = "Delegate one self-contained task to a listed agent and await its result.")
		public String spawn_agent(String agentId, String task) {
			if (!this.allowed.contains(agentId) || task == null || task.isBlank()) {
				throw new IllegalArgumentException("Invalid delegation");
			}
			return this.run.apply(agentId, task);
		}

	}

}
