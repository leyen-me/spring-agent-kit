package io.github.springagentkit.core;

@FunctionalInterface
public interface ToolPolicy {

	enum Decision {
		ALLOW, ASK, DENY
	}

	Decision decide(AgentRun run, String name, String arguments);

}
