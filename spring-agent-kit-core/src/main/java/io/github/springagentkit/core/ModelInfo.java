package io.github.springagentkit.core;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public record ModelInfo(String id, List<String> reasoningLevels, int contextLength, int outputLength, boolean vision) {

	public static final String REASONING_NONE = "none";

	public static final List<String> SUPPORTED_REASONING_LEVELS = List.of("none", "minimal", "low", "medium", "high",
			"xhigh");

	private static final Set<String> CANONICAL_REASONING_LEVELS = Set.copyOf(SUPPORTED_REASONING_LEVELS);

	private static final int DEFAULT_CONTEXT_LENGTH = 256000;

	private static final int DEFAULT_OUTPUT_LENGTH = 32000;

	public ModelInfo {
		if (id == null) {
			throw new IllegalArgumentException("Model id must not be null");
		}
		if (reasoningLevels == null || reasoningLevels.isEmpty()) {
			throw new IllegalArgumentException("reasoning-levels must not be empty");
		}
		reasoningLevels = List.copyOf(reasoningLevels);
		Set<String> seen = new HashSet<>();
		for (String level : reasoningLevels) {
			if (level == null || !CANONICAL_REASONING_LEVELS.contains(level)) {
				throw new IllegalArgumentException(
						"Unsupported reasoning level '" + level + "'; allowed values are " + SUPPORTED_REASONING_LEVELS);
			}
			if (!seen.add(level)) {
				throw new IllegalArgumentException("Duplicate reasoning level: " + level);
			}
		}
		if (!seen.contains(REASONING_NONE)) {
			throw new IllegalArgumentException("reasoning-levels must include 'none'");
		}
		if (contextLength < 1024 || contextLength > 10000000) {
			throw new IllegalArgumentException("context-length must be between 1024 and 10000000");
		}
		if (outputLength < 1 || outputLength > contextLength) {
			throw new IllegalArgumentException("output-length must be between 1 and context-length (" + contextLength + ")");
		}
	}

	public static ModelInfo defaults(String id) {
		return new ModelInfo(id, List.of(REASONING_NONE), DEFAULT_CONTEXT_LENGTH, DEFAULT_OUTPUT_LENGTH, false);
	}

}
