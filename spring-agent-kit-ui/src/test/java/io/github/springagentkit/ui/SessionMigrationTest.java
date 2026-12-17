package io.github.springagentkit.ui;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class SessionMigrationTest {

	@Test
	void existingDatabaseAddsSelectionColumnsAndPreservesLegacyData(@TempDir Path dir) throws Exception {
		Path database = dir.resolve("legacy.db");
		try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
				Statement statement = connection.createStatement()) {
			statement.execute("""
					CREATE TABLE sak_sessions (
					    id VARCHAR(36) PRIMARY KEY,
					    owner_id VARCHAR(64) NOT NULL,
					    agent_id VARCHAR(128) NOT NULL,
					    title VARCHAR(256) NOT NULL,
					    status VARCHAR(32) NOT NULL DEFAULT 'idle',
					    updated_at BIGINT NOT NULL,
					    event_no BIGINT NOT NULL DEFAULT 0,
					    pinned BOOLEAN NOT NULL DEFAULT FALSE,
					    archived BOOLEAN NOT NULL DEFAULT FALSE
					)
					""");
			statement.execute("""
					CREATE TABLE sak_turns (
					    id VARCHAR(36) PRIMARY KEY,
					    session_id VARCHAR(36) NOT NULL REFERENCES sak_sessions(id),
					    client_id VARCHAR(128) NOT NULL,
					    seq BIGINT NOT NULL,
					    state VARCHAR(32) NOT NULL DEFAULT 'queued',
					    payload TEXT NOT NULL,
					    prompt TEXT NOT NULL,
					    result TEXT NULL,
					    UNIQUE(session_id,client_id),
					    UNIQUE(session_id,seq)
					)
					""");
			statement.execute("""
					CREATE TABLE sak_events (
					    session_id VARCHAR(36) NOT NULL REFERENCES sak_sessions(id),
					    seq BIGINT NOT NULL,
					    payload TEXT NOT NULL,
					    PRIMARY KEY(session_id,seq)
					)
					""");
			String owner = SessionStore.Db.ownerKey("alice");
			statement.execute("INSERT INTO sak_sessions(id,owner_id,agent_id,title,updated_at) VALUES('old-id','"
					+ owner + "','default','Legacy chat',1)");
			statement.execute("""
					INSERT INTO sak_turns(id,session_id,client_id,seq,state,payload,prompt)
					VALUES('turn-1','old-id','client-1',0,'queued',
					'{"message":"old message","clientMessageId":"client-1","mode":"queue","model":"","attachments":[]}',
					'old message')
					""");
		}
		var properties = new AgentStorageProperties("jdbc:sqlite:" + database, null, null);
		try (var store = new SessionStore(properties)) {
			SessionStore.Session session = store.transaction(db -> {
				var migrated = db.owned("alice", "old-id");
				db.setPreference("alice", "high");
				return migrated;
			});
			assertThat(session.title()).isEqualTo("Legacy chat");
			assertThat(session.model()).isEmpty();
			assertThat(session.reasoningLevel()).isEqualTo("none");
			assertThat(session.status()).isEqualTo("error");
			var events = store.transaction(db -> db.events("old-id", 0));
			assertThat(events).extracting(SessionStore.Event::type).containsExactly("user", "error");
			String preference = store.transaction(db -> db.preference("alice"));
			assertThat(preference).isEqualTo("high");
		}
		try (var store = new SessionStore(properties)) {
			String preference = store.transaction(db -> db.preference("alice"));
			assertThat(preference).isEqualTo("high");
			String model = store.transaction(db -> db.owned("alice", "old-id").model());
			assertThat(model).isEmpty();
		}
	}

}
