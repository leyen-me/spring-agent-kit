package io.github.springagentkit.ui;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.github.springagentkit.core.AgentAttachment;
import io.github.springagentkit.core.AgentChannel;
import io.github.springagentkit.core.AgentDefinition;
import io.github.springagentkit.core.AgentEngine;
import io.github.springagentkit.core.AgentInfo;
import io.github.springagentkit.core.AgentRun;
import io.github.springagentkit.core.SpringAiAgentEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class SessionRecoveryTest {

	@Test
	void restartPreservesCompletedHistoryAndFailsPendingTurns(@TempDir Path dir) throws Exception {
		var properties = new AgentStorageProperties("jdbc:sqlite:" + dir.resolve("test.db"), null, null);
		String id;
		try (var store = new SessionStore(properties)) {
			id = store.transaction(db -> {
				var session = db.create("u", "demo", "test");
				var done = db.insert(session, new SessionInput("first", null, null, null, null));
				db.finish(done, "done", "hello");
				db.insert(session, new SessionInput("second", null, null, null, null));
				return session.id();
			});
		}
		try (var store = new SessionStore(properties)) {
			var events = store.transaction(db -> db.events(id, 0));
			assertThat(events).extracting(SessionStore.Event::type).containsExactly("queued", "done", "queued", "user", "error");
			assertThat(events.get(1).data()).containsEntry("text", "hello");
		}
	}

	@Test
	void extractedPdfAndMultipleSteersStayInOrder() throws Exception {
		CountDownLatch release = new CountDownLatch(1);
		var engine = new AgentEngine() {
			@Override
			public List<AgentInfo> agents() {
				return List.of(new AgentInfo("test", "Test", List.of()));
			}

			@Override
			public void run(AgentRun request, AgentChannel channel) {
				try {
					release.await(5, TimeUnit.SECONDS);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
				var file = request.attachments().get(0);
				String text = new String(file.data(), StandardCharsets.UTF_8);
				String combined = file.mimeType() + ":" + text + ":" + channel.pollSteer() + ":" + channel.pollSteer();
				channel.emit("final", Map.of("text", combined));
			}
		};
		try (var store = new SessionStore(new AgentStorageProperties("jdbc:sqlite::memory:", null, null));
				var runtime = new SessionRuntime(engine, store, attachment -> "extracted")) {
			String id = store.transaction(db -> db.create("u", "demo", "test")).id();
			var file = new AgentAttachment("example.pdf", "application/pdf", "%PDF-".getBytes(StandardCharsets.US_ASCII));
			runtime.submit("u", id, new SessionInput("first", null, null, null, List.of(file)));
			runtime.submit("u", id, new SessionInput("second", null, "steer", null, null));
			runtime.submit("u", id, new SessionInput("third", null, "steer", null, null));
			release.countDown();
			await().until(() -> store.transaction(db -> db.owned("u", id)).status().equals("idle"));
			var turns = store.transaction(db -> db.query("SELECT prompt,result FROM sak_turns WHERE state='done'",
					rs -> List.of(rs.getString(1), rs.getString(2))));
			assertThat(turns).containsExactly(List.of("first\nsecond\nthird", "text/plain:extracted:second:third"));
		}
	}

	@Test
	void defaultAgentPersistsAndRunsHostDefaultModel() throws Exception {
		var prompts = new CopyOnWriteArrayList<Prompt>();
		var model = new ChatModel() {
			@Override
			public ChatOptions getOptions() {
				return ToolCallingChatOptions.builder().model("deepseek-flash").build();
			}

			@Override
			public ChatResponse call(Prompt prompt) {
				throw new UnsupportedOperationException();
			}

			@Override
			public Flux<ChatResponse> stream(Prompt prompt) {
				prompts.add(prompt);
				return Flux.just(new ChatResponse(List.of(new Generation(new AssistantMessage("hello")))));
			}
		};
		var definition = AgentDefinition.of("default", "Assistant", null, List.of());
		try (var engine = new SpringAiAgentEngine(model, List.of(definition), Map.of(), Map.of(), null);
				var store = new SessionStore(new AgentStorageProperties("jdbc:sqlite::memory:", null, null));
				var runtime = new SessionRuntime(engine, store, null)) {
			String id = store.transaction(db -> db.create("u", "demo", "default")).id();
			runtime.submit("u", id, new SessionInput("first", null, null, null, null));
			await().untilAsserted(() -> {
				List<String> turns = store.transaction(db -> db.query(
						"SELECT result FROM sak_turns WHERE state='done'", rs -> rs.getString(1)));
				assertThat(turns).containsExactly("hello");
			});
			SessionStore.Session session = store.transaction(db -> db.owned("u", id));
			assertThat(session.model()).isEqualTo("deepseek-flash");
			assertThat(session.status()).isEqualTo("idle");
			assertThat(prompts).hasSize(1);
			assertThat(((ToolCallingChatOptions) prompts.get(0).getOptions()).getModel())
					.isEqualTo("deepseek-flash");
		}
	}

	@Test
	void cancelInterruptsRunningTurnAndMarksItCancelled() throws Exception {
		CountDownLatch started = new CountDownLatch(1);
		var interrupted = new java.util.concurrent.atomic.AtomicBoolean();
		var engine = new AgentEngine() {
			@Override
			public List<AgentInfo> agents() {
				return List.of(new AgentInfo("test", "Test", List.of()));
			}

			@Override
			public void run(AgentRun request, AgentChannel channel) {
				started.countDown();
				try {
					new CountDownLatch(1).await(5, TimeUnit.SECONDS);
				}
				catch (InterruptedException ex) {
					interrupted.set(true);
					Thread.currentThread().interrupt();
				}
				channel.emit("delta", Map.of("text", "hello"));
			}
		};
		try (var store = new SessionStore(new AgentStorageProperties("jdbc:sqlite::memory:", null, null));
				var runtime = new SessionRuntime(engine, store, null)) {
			String id = store.transaction(db -> db.create("u", "demo", "test")).id();
			runtime.submit("u", id, new SessionInput("first", null, null, null, null));
			assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
			runtime.control("u", id, "cancel", null, null);
			await().until(() -> store.transaction(db -> db.owned("u", id)).status().equals("idle"));
			assertThat(interrupted).isTrue();
			var events = store.transaction(db -> db.events(id, 0));
			assertThat(events).extracting(SessionStore.Event::type).containsExactly("queued", "user", "cancelled");
		}
	}

	@Test
	void historicalPausedStatusRemainsReadable() throws Exception {
		try (var store = new SessionStore(new AgentStorageProperties("jdbc:sqlite::memory:", null, null))) {
			String id = store.transaction(db -> db.create("u", "demo", "test")).id();
			store.transaction(db -> {
				db.update("UPDATE sak_sessions SET status='paused' WHERE id=?", id);
				return null;
			});
			SessionStore.Session session = store.transaction(db -> db.owned("u", id));
			assertThat(session.status()).isEqualTo("paused");
		}
	}

}
