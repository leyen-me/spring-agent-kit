package io.github.springagentkit.core;

import java.util.Map;

public interface AgentChannel {

	void emit(String type, Map<String, Object> data);

	String ask(String type, Map<String, Object> data);

	boolean cancelled();

	default String pollSteer() {
		return null;
	}

}
