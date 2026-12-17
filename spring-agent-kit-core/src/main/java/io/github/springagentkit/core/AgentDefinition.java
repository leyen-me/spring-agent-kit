package io.github.springagentkit.core;

import java.util.List;
import java.util.Map;

public record AgentDefinition(String id, String name, String systemPrompt, List<String> models, List<String> tools,
		List<String> skills, Map<String, ToolPolicy.Decision> permissions, Integer maxSteps, Integer maxTokens,
		Integer contextChars, Integer timeoutSeconds, Integer toolTimeoutSeconds, List<String> delegates,
		List<String> backgroundTools) {

	public AgentDefinition {
		if (id == null || !id.matches("[a-zA-Z0-9_-]{1,64}")) {
			throw new IllegalArgumentException("Invalid agent id");
		}
		name = name == null || name.isBlank() ? id : name;
		models = copy(models);
		tools = copy(tools);
		skills = copy(skills);
		delegates = copy(delegates);
		backgroundTools = copy(backgroundTools);
		if (!tools.containsAll(backgroundTools)) {
			throw new IllegalArgumentException("background-tools must be a subset of tools");
		}
		permissions = permissions == null ? Map.of() : Map.copyOf(permissions);
		maxSteps = limit(maxSteps, 24, 1, 256);
		maxTokens = limit(maxTokens, 128000, 1, 10000000);
		contextChars = limit(contextChars, 96000, 4096, 4000000);
		timeoutSeconds = limit(timeoutSeconds, 600, 1, 86400);
		toolTimeoutSeconds = limit(toolTimeoutSeconds, 60, 1, 3600);
	}

	public static AgentDefinition of(String id, String name, String systemPrompt, List<String> tools) {
		return new AgentDefinition(id, name, systemPrompt, null, tools, null, null, null, null, null, null, null, null, null);
	}

	private static List<String> copy(List<String> values) {
		return values == null ? List.of() : List.copyOf(values);
	}

	private static int limit(Integer value, int fallback, int min, int max) {
		if (value != null && (value < min || value > max)) {
			throw new IllegalArgumentException("Agent limit must be between " + min + " and " + max);
		}
		return value == null ? fallback : value;
	}

}
