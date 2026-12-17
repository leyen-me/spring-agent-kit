package io.github.springagentkit.ui;

import java.io.IOException;

import io.github.springagentkit.core.AgentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Serves the built-in Agent UI page and its streaming chat endpoint.
 */
@Controller
public class AgentUiController {

	private static final Logger logger = LoggerFactory.getLogger(AgentUiController.class);

	private static final long SSE_TIMEOUT_MILLIS = 180_000L;

	private final AgentService agentService;

	private final AgentUiProperties properties;

	public AgentUiController(AgentService agentService, AgentUiProperties properties) {
		this.agentService = agentService;
		this.properties = properties;
	}

	@GetMapping({ "${spring-agent-kit.ui.path:/agent}", "${spring-agent-kit.ui.path:/agent}/" })
	public String index(Model model) {
		model.addAttribute("title", this.properties.getTitle());
		model.addAttribute("apiPath", this.properties.getNormalizedPath() + "/api/chat");
		return "spring-agent-kit/index";
	}

	@PostMapping(value = "${spring-agent-kit.ui.path:/agent}/api/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public SseEmitter chat(@RequestBody ChatRequest request) {
		String message = (request != null) ? request.message() : null;
		if (message == null || message.isBlank()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "message must not be blank");
		}

		SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MILLIS);
		Disposable subscription = this.agentService.stream(message.strip()).subscribe(
				chunk -> send(emitter, "delta", chunk),
				error -> {
					logger.warn("Agent stream failed: {}", error.getMessage());
					send(emitter, "error", describe(error));
					emitter.complete();
				},
				() -> {
					send(emitter, "done", "[DONE]");
					emitter.complete();
				});
		emitter.onCompletion(subscription::dispose);
		emitter.onTimeout(() -> {
			subscription.dispose();
			emitter.complete();
		});
		emitter.onError((error) -> subscription.dispose());
		return emitter;
	}

	private static void send(SseEmitter emitter, String event, String data) {
		try {
			emitter.send(SseEmitter.event().name(event).data(data));
		}
		catch (IOException | IllegalStateException ex) {
			// Client disconnected or the emitter is already closed.
			logger.debug("Failed to send SSE event '{}': {}", event, ex.getMessage());
			emitter.completeWithError(ex);
		}
	}

	private static String describe(Throwable error) {
		Throwable cause = NestedExceptionUtils.getMostSpecificCause(error);
		String message = (cause != null && cause.getMessage() != null) ? cause.getMessage() : error.toString();
		if (message.length() > 500) {
			message = message.substring(0, 500) + "...";
		}
		return message;
	}

}
