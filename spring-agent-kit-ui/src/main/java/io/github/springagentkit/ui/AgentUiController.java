package io.github.springagentkit.ui;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import io.github.springagentkit.core.AgentService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Serves the built-in Agent UI page and its streaming chat endpoint.
 */
@ConditionalOnBean(AgentUiAutoConfiguration.class)
@Controller
public class AgentUiController {

	private static final Logger logger = LoggerFactory.getLogger(AgentUiController.class);

	private static final long SSE_TIMEOUT_MILLIS = 180_000L;

	private static final Pattern SESSION_ID = Pattern.compile(
			"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

	private final Set<SseEmitter> subscribers = ConcurrentHashMap.newKeySet();

	private volatile boolean shuttingDown;

	private final AgentService agentService;

	private final AgentUiProperties properties;

	private final AgentUserProvider users;

	private final boolean pdf;

	private final String cssVersion;

	private final String jsVersion;

	public AgentUiController(AgentService agentService, AgentUiProperties properties) {
		this(agentService, properties, request -> null, false);
	}

	AgentUiController(AgentService agentService, AgentUiProperties properties, AgentUserProvider users, boolean pdf) {
		this.pdf = pdf;
		this.users = users;
		this.agentService = agentService;
		this.properties = properties;
		this.cssVersion = assetVersion("META-INF/resources/spring-agent-kit/agent.css");
		this.jsVersion = assetVersion("META-INF/resources/spring-agent-kit/agent.js");
	}

	static String assetVersion(String path) {
		try (var input = new ClassPathResource(path).getInputStream()) {
			return contentVersion(input.readAllBytes());
		}
		catch (IOException | RuntimeException ex) {
			logger.warn("Unable to version built-in asset {}", path);
			return "0";
		}
	}

	static String contentVersion(byte[] content) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
			return HexFormat.of().formatHex(digest).substring(0, 16);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	@GetMapping({ "${spring-agent-kit.ui.path:/agent}", "${spring-agent-kit.ui.path:/agent}/" })
	public String index(Model model, HttpServletRequest request, HttpServletResponse response) {
		users.currentUser(request);
		response.setHeader("Cache-Control", "no-store");
		return index(model);
	}

	@GetMapping({ "${spring-agent-kit.ui.path:/agent}/c/{id}", "${spring-agent-kit.ui.path:/agent}/c/{id}/" })
	public String session(@PathVariable("id") String id, Model model, HttpServletRequest request,
			HttpServletResponse response) {
		validateSessionId(id);
		return index(model, request, response);
	}

	private static void validateSessionId(String id) {
		if (id == null || id.length() != 36 || !SESSION_ID.matcher(id).matches()) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		}
		try {
			UUID.fromString(id);
		}
		catch (IllegalArgumentException ex) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		}
	}

	public String index(Model model) {
		model.addAttribute("pdf", pdf);
		model.addAttribute("logo", properties.getLogo());
		model.addAttribute("welcome", properties.getWelcome());
		model.addAttribute("suggestions", properties.getSuggestions());
		model.addAttribute("title", this.properties.getTitle());
		model.addAttribute("apiPath", this.properties.getNormalizedPath() + "/api/chat");
		model.addAttribute("cssVersion", this.cssVersion);
		model.addAttribute("jsVersion", this.jsVersion);
		if (this.properties.getAccentColor() != null) {
			model.addAttribute("themeCss", ThemePalette.fromAccent(this.properties.getAccentColor()).css());
		}
		return "spring-agent-kit/index";
	}

	@PostMapping(value = "${spring-agent-kit.ui.path:/agent}/api/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public SseEmitter chat(@RequestBody ChatRequest request) {
		String message = (request != null) ? request.message() : null;
		if (message == null || message.isBlank()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "message must not be blank");
		}

		SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MILLIS);
		subscribers.add(emitter);
		if (shuttingDown) {
			subscribers.remove(emitter);
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
		}
		emitter.onCompletion(() -> subscribers.remove(emitter));
		Disposable subscription = Flux.defer(() -> this.agentService.stream(message.strip())).subscribe(
				chunk -> send(emitter, "delta", chunk),
				error -> {
					logger.warn("Agent stream failed: {}", error.getClass().getSimpleName());
					send(emitter, "error", "Agent unavailable. Check model configuration.");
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

	void shutdown() {
		shuttingDown = true;
		subscribers.forEach(SseEmitter::complete);
		subscribers.clear();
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
}
