package io.github.springagentkit.autoconfigure;

/** Host search adapter. Enforce upstream timeouts, result limits, and access controls in the adapter. */
@FunctionalInterface
public interface WebSearchProvider {

	String search(String query);

}
