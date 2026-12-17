package io.github.springagentkit.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record AgentInfo(String id, String name, List<String> models, String defaultModel,
		Map<String, ModelInfo> modelMetadata, List<SkillInfo> skills) {

	public AgentInfo {
		models = models == null ? List.of() : List.copyOf(models);
		defaultModel = defaultModel == null ? "" : defaultModel;
		Map<String, ModelInfo> metadata = new LinkedHashMap<>();
		if (modelMetadata != null) {
			for (Map.Entry<String, ModelInfo> entry : modelMetadata.entrySet()) {
				if (entry.getKey() == null || entry.getValue() == null) {
					throw new IllegalArgumentException("Invalid model metadata");
				}
				metadata.put(entry.getKey(), entry.getValue());
			}
		}
		modelMetadata = Collections.unmodifiableMap(metadata);
		skills = skills == null ? List.of() : List.copyOf(skills);
	}

	public AgentInfo(String id, String name, List<String> models) {
		this(id, name, models, defaultModel(models), defaultMetadata(models), List.of());
	}

	public AgentInfo(String id, String name, List<String> models, String defaultModel,
			Map<String, ModelInfo> modelMetadata) {
		this(id, name, models, defaultModel, modelMetadata, List.of());
	}

	private static String defaultModel(List<String> models) {
		return models == null || models.isEmpty() ? "" : models.get(0);
	}

	private static Map<String, ModelInfo> defaultMetadata(List<String> models) {
		if (models == null || models.isEmpty()) {
			return Map.of();
		}
		Map<String, ModelInfo> metadata = new LinkedHashMap<>();
		for (String model : models) {
			if (model != null && !model.isBlank()) {
				metadata.put(model, ModelInfo.defaults(model));
			}
		}
		return metadata;
	}

}
