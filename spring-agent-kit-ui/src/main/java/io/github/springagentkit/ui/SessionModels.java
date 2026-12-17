package io.github.springagentkit.ui;

import io.github.springagentkit.core.AgentInfo;
import io.github.springagentkit.core.ModelInfo;
import io.github.springagentkit.ui.SessionStore.Session;

import static io.github.springagentkit.ui.SessionInput.check;

final class SessionModels {

	private SessionModels() {
	}

	static String defaultModel(AgentInfo agent) {
		return agent.defaultModel() == null ? "" : agent.defaultModel();
	}

	static ModelInfo info(AgentInfo agent, String model) {
		String name = model == null ? "" : model;
		if (agent.modelMetadata() != null) {
			ModelInfo info = agent.modelMetadata().get(name);
			if (info != null) {
				return info;
			}
		}
		return ModelInfo.defaults(name);
	}

	static String createModel(AgentInfo agent, String requested) {
		if (requested == null || requested.isBlank()) {
			return defaultModel(agent);
		}
		if (agent.models().isEmpty()) {
			check(requested.equals(defaultModel(agent)));
		}
		else {
			check(agent.models().contains(requested));
		}
		return requested;
	}

	static String messageModel(AgentInfo agent, Session session, String requested) {
		if (requested != null && !requested.isBlank()) {
			check(agent.models().contains(requested));
			return requested;
		}
		String stored = session.model();
		if (stored != null && !stored.isBlank() && storedAllowed(agent, stored)) {
			return stored;
		}
		return defaultModel(agent);
	}

	static String sessionModel(AgentInfo agent, String stored) {
		if (stored != null && !stored.isBlank() && storedAllowed(agent, stored)) {
			return stored;
		}
		return defaultModel(agent);
	}

	private static boolean storedAllowed(AgentInfo agent, String model) {
		return agent.models().isEmpty() ? model.equals(defaultModel(agent)) : agent.models().contains(model);
	}

	static void checkReasoning(ModelInfo info, String level) {
		check(level != null && !level.isBlank() && info.reasoningLevels().contains(level));
	}

	static String supportedOrNone(ModelInfo info, String level) {
		return level != null && info.reasoningLevels().contains(level) ? level : ModelInfo.REASONING_NONE;
	}

}
