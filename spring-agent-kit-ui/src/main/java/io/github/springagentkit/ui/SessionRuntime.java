package io.github.springagentkit.ui;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import io.github.springagentkit.core.AgentAttachment;
import io.github.springagentkit.core.AgentChannel;
import io.github.springagentkit.core.AgentEngine;
import io.github.springagentkit.core.AgentInfo;
import io.github.springagentkit.core.AgentMessage;
import io.github.springagentkit.core.AgentRun;
import io.github.springagentkit.core.ModelInfo;
import io.github.springagentkit.ui.SessionStore.Db;
import io.github.springagentkit.ui.SessionStore.Session;
import io.github.springagentkit.ui.SessionStore.Turn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class SessionRuntime implements AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(SessionRuntime.class);
	private final ExecutorService workers = Executors.newFixedThreadPool(16);
	private final Map<String, Execution> active = new HashMap<>();
	private final AgentEngine engine;
	private final SessionStore store;
	private final DocumentParser parser;
	private boolean closed;

	SessionRuntime(AgentEngine engine, SessionStore store, DocumentParser parser) {
		this.parser = parser;
		this.engine = engine;
		this.store = store;
	}

	AgentInfo agent(String id) {
		return engine.agents().stream().filter(a -> id == null || a.id().equals(id)).findFirst()
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
	}

	synchronized String submit(String owner, String id, SessionInput input) {
		if (closed || (!active.containsKey(id) && active.size() >= 64)) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
		}
		String turnId = store.transaction(db -> {
			Session session = db.owned(owner, id);
			AgentInfo agent = agent(session.agentId());
			String model = SessionModels.messageModel(agent, session, input.model());
			ModelInfo info = SessionModels.info(agent, model);
			input.validate(agent, parser != null, info);
			String reasoningLevel;
			boolean savePreference = false;
			if (!input.reasoningLevel().isEmpty()) {
				SessionModels.checkReasoning(info, input.reasoningLevel());
				reasoningLevel = input.reasoningLevel();
				savePreference = true;
			}
			else {
				reasoningLevel = SessionModels.supportedOrNone(info, session.reasoningLevel());
			}
			var existing = db.query("SELECT id FROM sak_turns WHERE session_id=? AND client_id=?",
					rs -> rs.getString(1), id, input.clientMessageId());
			if (!existing.isEmpty()) {
				return existing.get(0);
			}
			if (db.query("SELECT count(*) FROM sak_turns WHERE session_id=? AND state='queued'",
					rs -> rs.getInt(1), id).get(0) >= 16) {
				throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
			}
			if (savePreference) {
				db.setPreference(owner, reasoningLevel);
			}
			if (!model.equals(session.model()) || !reasoningLevel.equals(session.reasoningLevel())) {
				db.updateSelection(id, model, reasoningLevel);
			}
			return db.insert(session, input).id();
		});
		schedule(owner, id);
		return turnId;
	}

	private AgentAttachment extract(AgentAttachment file) {
		if (!"application/pdf".equals(file.mimeType())) {
			return file;
		}
		String text = parser.parsePdf(file);
		if (text == null || text.isBlank() || text.length() > 65536) {
			throw new IllegalArgumentException("Invalid PDF extraction result");
		}
		return new AgentAttachment(file.name(), "text/plain", text.getBytes(StandardCharsets.UTF_8));
	}

	private synchronized void schedule(String owner, String id) {
		if (closed || active.containsKey(id)) {
			return;
		}
		Execution execution = store.transaction(db -> {
			Session session = db.owned(owner, id);
			var pending = db.query("SELECT * FROM sak_turns WHERE session_id=? AND state='queued' ORDER BY seq LIMIT 1",
					Db::turn, id);
			if (pending.isEmpty()) {
				return null;
			}
			Turn turn = pending.get(0);
			db.update("UPDATE sak_turns SET state='running' WHERE id=?", turn.id());
			db.status(id, "running");
			db.emit(turn, "user", Map.of("text", turn.input().message(), "model", turn.input().model()));
			return new Execution(owner, session, turn);
		});
		if (execution != null) {
			active.put(id, execution);
			workers.execute(execution);
		}
	}

	synchronized void control(String owner, String id, String action, String interaction, String answer) {
		store.transaction(db -> db.owned(owner, id));
		Execution run = active.get(id);
		if ("retry".equals(action) && run == null) {
			SessionInput last = store.transaction(db -> db.query(
					"SELECT * FROM sak_turns WHERE session_id=? ORDER BY seq DESC LIMIT 1", Db::turn, id)
					.stream().findFirst().filter(t -> "error".equals(t.state()) || "cancelled".equals(t.state()))
					.orElseThrow(SessionRuntime::conflict).input());
			submit(owner, id, new SessionInput(last.message(), null, null, last.model(), last.attachments()));
			return;
		}
		if (run == null || run.cancelled) {
			throw conflict();
		}
		switch (action) {
			case "cancel" -> run.cancel();
			case "pause" -> {
				if (run.pause != null || run.interaction != null) {
					throw conflict();
				}
				run.transition("paused", "paused", Map.of());
				run.pause = new CompletableFuture<>();
			}
			case "resume" -> {
				if (run.pause == null) {
					throw conflict();
				}
				run.transition("running", "resumed", Map.of());
				run.pause.complete("");
				run.pause = null;
			}
			case "answers" -> {
				if (run.interaction == null || !run.interaction.equals(interaction)) {
					throw conflict();
				}
				run.transition("running", "answered", Map.of("interactionId", interaction));
				run.interaction = null;
				run.response.complete(answer);
			}
			default -> throw conflict();
		}
	}

	private static ResponseStatusException conflict() {
		return new ResponseStatusException(HttpStatus.CONFLICT);
	}

	synchronized void stop() {
		if (!closed) {
			closed = true;
			active.values().forEach(Execution::cancel);
			workers.shutdown();
		}
	}

	@Override
	public void close() throws InterruptedException {
		stop();
		if (!workers.awaitTermination(10, TimeUnit.SECONDS)) {
			workers.shutdownNow();
		}
	}

	private final class Execution implements Runnable, AgentChannel {

		private final String owner;
		private final Session session;
		private final Turn turn;
		private final StringBuilder content = new StringBuilder();
		private volatile boolean cancelled;
		private Thread worker;
		private String interaction;
		private CompletableFuture<String> response;
		private CompletableFuture<String> pause;

		Execution(String owner, Session session, Turn turn) {
			this.owner = owner;
			this.session = session;
			this.turn = turn;
		}

		@Override
		public void run() {
			String id = session.id();
			boolean failed = false;
			try {
				synchronized (SessionRuntime.this) {
					worker = Thread.currentThread();
				}
				checkpoint();
				List<AgentMessage> history = store.transaction(db -> history(db, id));
				SessionInput input = turn.input();
				engine.run(new AgentRun(session.agentId(), session.model(), owner, id, history, input.message(),
						input.attachments().stream().map(SessionRuntime.this::extract).toList(),
						session.reasoningLevel()), this);
				checkpoint();
			}
			catch (RuntimeException ex) {
				failed = true;
				if (!cancelled) {
					log.warn("Agent turn {} failed ({})", turn.id(), ex.getClass().getSimpleName());
				}
			}
			finally {
				synchronized (SessionRuntime.this) {
					active.remove(id);
					Thread.interrupted();
					String type = cancelled ? "cancelled" : failed ? "error" : "done";
					String result = cancelled ? content.toString() : failed ? "Agent failed. Check model and tool configuration." : content.toString();
					store.transaction(db -> {
						db.finish(turn, type, result);
						return null;
					});
					schedule(owner, id);
				}
			}
		}

		private List<AgentMessage> history(Db db, String id) throws SQLException {
			var messages = new ArrayList<AgentMessage>();
			for (var pair : db.query("""
					SELECT prompt,result FROM sak_turns WHERE session_id=? AND state='done' ORDER BY seq DESC LIMIT 100
					""", rs -> new String[] {rs.getString(1), rs.getString(2)}, id)) {
				messages.add(0, new AgentMessage("assistant", pair[1]));
				messages.add(0, new AgentMessage("user", pair[0]));
			}
			return messages;
		}

		private void checkpoint() {
			CompletableFuture<String> barrier;
			synchronized (SessionRuntime.this) {
				if (cancelled) {
					throw new CancellationException();
				}
				barrier = pause;
			}
			if (barrier != null) {
				barrier.orTimeout(15, TimeUnit.MINUTES).join();
			}
		}

		private void transition(String status, String type, Map<String, Object> data) {
			store.transaction(db -> {
				db.status(session.id(), status);
				db.emit(turn, type, data);
				return null;
			});
		}

		@Override
		public void emit(String type, Map<String, Object> data) {
			checkpoint();
			if ("delta".equals(type)) {
				content.append(data.get("text"));
			}
			if ("final".equals(type)) {
				content.setLength(0);
				content.append(data.get("text"));
			}
			store.transaction(db -> {
				db.emit(turn, type, data);
				return null;
			});
		}

		@Override
		public String ask(String type, Map<String, Object> data) {
			for (;;) {
				checkpoint();
				synchronized (SessionRuntime.this) {
					if (pause != null || cancelled) {
						continue;
					}
					interaction = UUID.randomUUID().toString();
					response = new CompletableFuture<>();
					var payload = new HashMap<>(data);
					payload.put("interactionId", interaction);
					transition("waiting_user", type, payload);
					break;
				}
			}
			return response.orTimeout(15, TimeUnit.MINUTES).join();
		}

		@Override
		public String pollSteer() {
			checkpoint();
			return store.transaction(db -> {
				var queued = db.query("SELECT * FROM sak_turns WHERE session_id=? AND state='queued' ORDER BY seq",
						Db::turn, session.id());
				for (Turn item : queued) {
					if ("steer".equals(item.input().mode())) {
						db.update("UPDATE sak_turns SET state='steered' WHERE id=?", item.id());
						db.update("UPDATE sak_turns SET prompt=? WHERE id=?", db.query("SELECT prompt FROM sak_turns WHERE id=?", rs -> rs.getString(1), turn.id()).get(0) + "\n"
								+ item.input().message(), turn.id());
						db.emit(item, "steered", Map.of("text", item.input().message(), "parentId", turn.id()));
						return item.input().message();
					}
				}
				return null;
			});
		}

		private void cancel() {
			cancelled = true;
			if (worker != null) {
				worker.interrupt();
			}
			if (pause != null) {
				pause.cancel(false);
			}
			if (response != null) {
				response.cancel(false);
			}
		}

		@Override
		public boolean cancelled() {
			return cancelled;
		}
	}

}
