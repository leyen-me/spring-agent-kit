package io.github.springagentkit.ui;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.github.springagentkit.core.AgentEngine;
import io.github.springagentkit.core.AgentInfo;
import io.github.springagentkit.core.ModelInfo;
import io.github.springagentkit.ui.SessionStore.Db;
import io.github.springagentkit.ui.SessionStore.Session;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static io.github.springagentkit.ui.SessionInput.check;

@ConditionalOnBean(AgentUiAutoConfiguration.class)
@RestController
@RequestMapping("${spring-agent-kit.ui.path:/agent}/api")
final class SessionController {

	record Details(String title, String agentId, Boolean pinned, Boolean archived, String model,
			String reasoningLevel) {}
	record Answer(String interactionId, String answer) {}
	record Fork(String turnId) {}
	record Pair(String message, String result) {}
	record Archive(String title, String agentId, List<Pair> turns) {}

	private final AgentUserProvider users;
	private final AgentEngine engine;
	private final SessionStore store;
	private final SessionRuntime runtime;
	private final SessionEvents events;

	SessionController(AgentUserProvider users, AgentEngine engine, SessionStore store, SessionRuntime runtime,
			SessionEvents events) {
		this.users = users;
		this.engine = engine;
		this.store = store;
		this.runtime = runtime;
		this.events = events;
	}

	private String owner(HttpServletRequest request) {
		String user = users.currentUser(request);
		if (user == null || user.isBlank()) {
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
		}
		return user;
	}

	private static String title(String text) {
		check(text != null && !text.isBlank() && text.length() <= 256);
		return text.strip();
	}

	@GetMapping("/agents")
	List<AgentInfo> agents(HttpServletRequest request) {
		owner(request);
		return engine.agents();
	}

	@GetMapping("/preferences")
	Map<String, String> preferences(HttpServletRequest request) {
		String user = owner(request);
		return Map.of("reasoningLevel", store.transaction(db -> db.preference(user)));
	}

	@GetMapping("/sessions/{id}")
	Session session(HttpServletRequest request, @PathVariable UUID id) {
		String user = owner(request);
		return store.transaction(db -> db.owned(user, id.toString()));
	}

	@GetMapping("/sessions")
	List<Session> sessions(HttpServletRequest request, @RequestParam(defaultValue = "0") int offset,
			@RequestParam(defaultValue = "100") int limit, @RequestParam(defaultValue = "") String q) {
		String user = owner(request);
		check(limit > 0 && limit <= 100 && offset >= 0 && q.length() <= 256);
		String term = "%" + q.replace("!", "!!").replace("_", "!_").replace("%", "!%") + "%";
		return store.transaction(db -> db.query("""
				SELECT * FROM sak_sessions s WHERE owner_id=? AND (title LIKE ? ESCAPE '!' OR EXISTS
				(SELECT 1 FROM sak_turns t WHERE t.session_id=s.id AND
				(t.prompt LIKE ? ESCAPE '!' OR t.result LIKE ? ESCAPE '!')))
				ORDER BY pinned DESC,updated_at DESC,id LIMIT ? OFFSET ?
				""", Db::session, Db.ownerKey(user), term, term, term, limit, offset));
	}

	@PostMapping(value = "/sessions", consumes = MediaType.APPLICATION_JSON_VALUE)
	Session create(HttpServletRequest request, @RequestBody Details body) {
		String user = owner(request);
		String name = body.title() == null || body.title().isBlank() ? "New chat" : title(body.title());
		return store.transaction(db -> {
			AgentInfo agent = runtime.agent(body.agentId());
			String model = SessionModels.createModel(agent, body.model());
			ModelInfo info = SessionModels.info(agent, model);
			String reasoningLevel;
			if (body.reasoningLevel() != null && !body.reasoningLevel().isBlank()) {
				SessionModels.checkReasoning(info, body.reasoningLevel());
				reasoningLevel = body.reasoningLevel();
				db.setPreference(user, reasoningLevel);
			}
			else {
				reasoningLevel = SessionModels.supportedOrNone(info, db.preference(user));
			}
			return db.create(user, name, agent.id(), model, reasoningLevel);
		});
	}

	@PatchMapping(value = "/sessions/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
	Session change(HttpServletRequest request, @PathVariable UUID id, @RequestBody Details body) {
		String user = owner(request);
		return store.transaction(db -> {
			Session old = db.owned(user, id.toString());
			String model = old.model();
			String reasoningLevel = old.reasoningLevel() == null ? ModelInfo.REASONING_NONE : old.reasoningLevel();
			if (body.reasoningLevel() != null) {
				AgentInfo agent = runtime.agent(old.agentId());
				model = SessionModels.sessionModel(agent, old.model());
				ModelInfo info = SessionModels.info(agent, model);
				SessionModels.checkReasoning(info, body.reasoningLevel());
				if (!body.reasoningLevel().equals(reasoningLevel)) {
					reasoningLevel = body.reasoningLevel();
					db.setPreference(user, reasoningLevel);
				}
			}
			db.update("""
					UPDATE sak_sessions SET title=?,pinned=?,archived=?,model=?,reasoning_level=? WHERE id=?
					""", body.title() == null ? old.title() : title(body.title()),
					body.pinned() == null ? old.pinned() : body.pinned(),
					body.archived() == null ? old.archived() : body.archived(), model, reasoningLevel, old.id());
			return db.owned(user, old.id());
		});
	}

	@PostMapping(value = "/sessions/{id}/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
	Map<String, String> submit(HttpServletRequest request, @PathVariable UUID id, @RequestBody SessionInput input) {
		return Map.of("turnId", runtime.submit(owner(request), id.toString(), input));
	}

	@PostMapping(value = "/sessions/{id}/{action:pause|resume|retry|cancel}", consumes = MediaType.APPLICATION_JSON_VALUE)
	Map<String, Boolean> control(HttpServletRequest request, @PathVariable UUID id, @PathVariable String action) {
		runtime.control(owner(request), id.toString(), action, null, null);
		return Map.of("accepted", true);
	}

	@PostMapping(value = "/sessions/{id}/answers", consumes = MediaType.APPLICATION_JSON_VALUE)
	Map<String, Boolean> answer(HttpServletRequest request, @PathVariable UUID id, @RequestBody Answer answer) {
		check(answer.answer() != null && !answer.answer().isBlank() && answer.answer().length() <= 16384);
		runtime.control(owner(request), id.toString(), "answers", answer.interactionId(), answer.answer());
		return Map.of("accepted", true);
	}

	@GetMapping(value = "/sessions/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	SseEmitter events(HttpServletRequest request, HttpServletResponse response, @PathVariable UUID id,
			@RequestParam(defaultValue = "0") long after, @RequestHeader(name = "Last-Event-ID", required = false) Long last) {
		long cursor = last == null ? after : last;
		check(cursor >= 0);
		response.setHeader("Cache-Control", "no-store");
		response.setHeader("X-Accel-Buffering", "no");
		return events.subscribe(owner(request), id.toString(), cursor);
	}

	@GetMapping("/sessions/{id}/export")
	Archive export(HttpServletRequest request, @PathVariable UUID id) {
		return archive(owner(request), id.toString(), null);
	}

	private Archive archive(String owner, String id, String through) {
		return store.transaction(db -> {
			Session s = db.owned(owner, id);
			long end = through == null ? Long.MAX_VALUE : db.query(
					"SELECT seq FROM sak_turns WHERE session_id=? AND id=? AND state='done'", rs -> rs.getLong(1), id, through)
					.stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
			var pairs = db.query("""
					SELECT prompt,result FROM sak_turns WHERE session_id=? AND seq<=? AND state='done' ORDER BY seq LIMIT 1001
					""", rs -> new Pair(rs.getString(1), rs.getString(2)), id, end);
			check(pairs.size() <= 1000);
			return new Archive(s.title(), s.agentId(), pairs);
		});
	}

	@PostMapping(value = "/sessions/{id}/fork", consumes = MediaType.APPLICATION_JSON_VALUE)
	Session fork(HttpServletRequest request, @PathVariable UUID id, @RequestBody Fork body) {
		String user = owner(request);
		return restore(user, archive(user, id.toString(), body.turnId()));
	}

	@PostMapping(value = "/sessions/import", consumes = MediaType.APPLICATION_JSON_VALUE)
	Session importSession(HttpServletRequest request, @RequestBody Archive archive) {
		return restore(owner(request), archive);
	}

	private Session restore(String user, Archive archive) {
		check(archive.turns() != null && archive.turns().size() <= 1000);
		AgentInfo agent = runtime.agent(archive.agentId());
		long length = 0;
		for (Pair item : archive.turns()) {
			check(item != null && item.message() != null && !item.message().isBlank() && item.result() != null);
			length += (long) item.message().length() + item.result().length();
			check(item.message().length() <= 65536 && length <= 5_000_000);
		}
		return store.transaction(db -> {
			String model = SessionModels.defaultModel(agent);
			String reasoningLevel = SessionModels.supportedOrNone(SessionModels.info(agent, model), db.preference(user));
			Session session = db.create(user, title(archive.title()), agent.id(), model, reasoningLevel);
			for (Pair pair : archive.turns()) {
				var turn = db.insert(session, new SessionInput(pair.message(), null, null, null, null));
				db.emit(turn, "user", Map.of("text", pair.message()));
				db.emit(turn, "final", Map.of("text", pair.result()));
				db.finish(turn, "done", pair.result());
			}
			return db.owned(user, session.id());
		});
	}

}
