package io.github.springagentkit.ui;

/**
 * Request body for the built-in chat endpoint.
 *
 * @param message the user message
 */
public record ChatRequest(String message) {
}
