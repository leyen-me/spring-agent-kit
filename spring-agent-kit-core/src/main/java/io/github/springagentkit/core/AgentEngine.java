package io.github.springagentkit.core;

import java.util.List;

public interface AgentEngine {

	List<AgentInfo> agents();

	void run(AgentRun request, AgentChannel channel);

}
