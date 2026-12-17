package io.github.springagentkit.ui;

import jakarta.servlet.http.HttpServletRequest;

/** Must return a stable, globally unique identity including the tenant when applicable. */
@FunctionalInterface
public interface AgentUserProvider {

	String currentUser(HttpServletRequest request);

}
