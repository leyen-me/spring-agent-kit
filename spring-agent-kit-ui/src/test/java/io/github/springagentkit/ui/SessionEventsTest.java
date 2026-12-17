package io.github.springagentkit.ui;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SessionEventsTest {

	@Test
	void schedulesPromptDrainAndFastPollingOnlyWhileSessionIsActive() {
		assertThat(SessionEvents.nextDelayMillis(true, "idle")).isEqualTo(SessionEvents.BATCH_DELAY_MILLIS);
		assertThat(SessionEvents.nextDelayMillis(true, "running")).isEqualTo(SessionEvents.BATCH_DELAY_MILLIS);

		assertThat(SessionEvents.nextDelayMillis(false, "running")).isEqualTo(SessionEvents.ACTIVE_DELAY_MILLIS);
		assertThat(SessionEvents.nextDelayMillis(false, "waiting_user")).isEqualTo(SessionEvents.ACTIVE_DELAY_MILLIS);
		assertThat(SessionEvents.ACTIVE_DELAY_MILLIS).isLessThanOrEqualTo(20);

		assertThat(SessionEvents.nextDelayMillis(false, "idle")).isEqualTo(SessionEvents.IDLE_DELAY_MILLIS);
		assertThat(SessionEvents.nextDelayMillis(false, "error")).isEqualTo(SessionEvents.IDLE_DELAY_MILLIS);
		assertThat(SessionEvents.nextDelayMillis(false, null)).isEqualTo(SessionEvents.IDLE_DELAY_MILLIS);
		assertThat(SessionEvents.IDLE_DELAY_MILLIS).isEqualTo(250);
	}

	@Test
	void storeReadsSessionStatusAtomicallyWithEventsQuery() throws Exception {
		try (var store = new SessionStore(new AgentStorageProperties("jdbc:sqlite::memory:", null, null))) {
			String id = store.transaction(db -> db.create("u", "demo", "test")).id();
			String initial = store.transaction(db -> db.status(id));
			assertThat(initial).isEqualTo("idle");
			store.transaction(db -> {
				db.status(id, "running");
				return null;
			});
			String running = store.transaction(db -> db.status(id));
			assertThat(running).isEqualTo("running");
		}
	}

}
