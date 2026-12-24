package io.github.springagentkit.ui;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class SessionStore implements AutoCloseable {

	record Session(String id, String title, String agentId, String status, long updatedAt, boolean pinned,
			boolean archived, String model, String reasoningLevel) {}

	record Event(long id, String type, String turnId, Map<String, Object> data) {}

	record Turn(String id, String sessionId, String state, SessionInput input, String result) {}

	record TurnRow(String id, String clientId, long seq, String state, String payload, String prompt, String result) {}

	private static final Logger log = LoggerFactory.getLogger(SessionStore.class);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final AgentStorageProperties properties;

	private Connection connection;

	SessionStore(AgentStorageProperties properties) throws IOException {
		this.properties = properties;
		String ddl = new ClassPathResource("spring-agent-kit/sql/V1__sessions.sql")
				.getContentAsString(StandardCharsets.UTF_8);
		if (properties.url().startsWith("jdbc:mysql:")) {
			ddl = ddl.replace(" TEXT ", " LONGTEXT ");
		}
		String schema = ddl;
		try {
			transaction(db -> {
				for (String statement : schema.split(";")) {
					if (!statement.isBlank()) {
						db.update(statement);
					}
				}
				migrateSessions(db);
				for (Turn t : db.query("SELECT * FROM sak_turns WHERE state IN ('queued','running') ORDER BY session_id,seq", Db::turn)) {
					if ("queued".equals(t.state())) {
						db.emit(t, "user", Map.of("text", t.input().message(), "model", t.input().model(),
								"attachments", t.input().attachments(), "skill", t.input().skill()));
					}
					db.finish(t, "error", "Server restarted. Retry the request.");
				}
				return null;
			});
		}
		catch (RuntimeException ex) {
			close();
			throw ex;
		}
	}

	private static void migrateSessions(Db db) throws SQLException {
		Connection connection = db.connection();
		DatabaseMetaData metadata = connection.getMetaData();
		Set<String> columns = new HashSet<>();
		String catalog = connection.getCatalog();
		for (String table : List.of("sak_sessions", "SAK_SESSIONS")) {
			try (ResultSet rs = metadata.getColumns(catalog, null, table, null)) {
				while (rs.next()) {
					String name = rs.getString("COLUMN_NAME");
					if (name != null) {
						columns.add(name.toLowerCase(Locale.ROOT));
					}
				}
			}
			if (!columns.isEmpty()) {
				break;
			}
		}
		if (columns.isEmpty()) {
			try (var statement = connection.createStatement();
					ResultSet rs = statement.executeQuery("SELECT * FROM sak_sessions WHERE 1=0")) {
				var result = rs.getMetaData();
				for (int i = 1; i <= result.getColumnCount(); i++) {
					columns.add(result.getColumnName(i).toLowerCase(Locale.ROOT));
				}
			}
		}
		if (!columns.contains("model")) {
			db.update("ALTER TABLE sak_sessions ADD COLUMN model VARCHAR(128) NOT NULL DEFAULT ''");
		}
		if (!columns.contains("reasoning_level")) {
			db.update("ALTER TABLE sak_sessions ADD COLUMN reasoning_level VARCHAR(32) NOT NULL DEFAULT 'none'");
		}
	}

	interface Action<T> {
		T execute(Db db) throws SQLException;
	}

	interface Row<T> {
		T read(ResultSet rs) throws SQLException;
	}

	synchronized <T> T transaction(Action<T> action) {
		try {
			if (connection == null || connection.isClosed() || !connection.isValid(2)) {
				close();
				connection = DriverManager.getConnection(properties.url(), properties.username(), properties.password());
				if (properties.url().startsWith("jdbc:sqlite:")) {
					try (var statement = connection.createStatement()) {
						statement.execute("PRAGMA journal_mode=WAL");
						statement.execute("PRAGMA foreign_keys=ON");
					}
				}
				connection.setAutoCommit(false);
			}
			try {
				T result = action.execute(new Db(connection));
				connection.commit();
				return result;
			}
			catch (SQLException | RuntimeException ex) {
				connection.rollback();
				throw ex;
			}
		}
		catch (SQLException ex) {
			close();
			log.error("Agent storage operation failed (SQL state {}, code {})", ex.getSQLState(), ex.getErrorCode());
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Agent storage unavailable");
		}
	}

	@Override
	public synchronized void close() {
		if (connection != null) {
			try {
				connection.close();
			}
			catch (SQLException ex) {
				log.warn("Agent storage close failed (SQL state {})", ex.getSQLState());
			}
			connection = null;
		}
	}

	record Db(Connection connection) {

		private PreparedStatement prepare(String sql, Object... args) throws SQLException {
			PreparedStatement stmt = connection.prepareStatement(sql);
			try {
				for (int i = 0; i < args.length; i++) {
					stmt.setObject(i + 1, args[i]);
				}
				return stmt;
			}
			catch (SQLException ex) {
				stmt.close();
				throw ex;
			}
		}

		int update(String sql, Object... args) throws SQLException {
			try (var stmt = prepare(sql, args)) {
				return stmt.executeUpdate();
			}
		}

		<T> List<T> query(String sql, Row<T> row, Object... args) throws SQLException {
			try (var stmt = prepare(sql, args); var rs = stmt.executeQuery()) {
				List<T> rows = new ArrayList<>();
				while (rs.next()) {
					rows.add(row.read(rs));
				}
				return rows;
			}
		}

		static Session session(ResultSet rs) throws SQLException {
			String model = rs.getString("model");
			String reasoningLevel = rs.getString("reasoning_level");
			return new Session(rs.getString("id"), rs.getString("title"), rs.getString("agent_id"),
					rs.getString("status"), rs.getLong("updated_at"), rs.getBoolean("pinned"), rs.getBoolean("archived"),
					model == null ? "" : model, reasoningLevel == null || reasoningLevel.isBlank() ? "none" : reasoningLevel);
		}

		static Turn turn(ResultSet rs) throws SQLException {
			return new Turn(rs.getString("id"), rs.getString("session_id"), rs.getString("state"),
					JSON.readValue(rs.getString("payload"), SessionInput.class), rs.getString("result"));
		}

		static String ownerKey(String owner) {
			try {
				return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(owner.getBytes(StandardCharsets.UTF_8)));
			}
			catch (NoSuchAlgorithmException ex) {
				throw new IllegalStateException(ex);
			}
		}

		Session owned(String owner, String id) throws SQLException {
			return query("SELECT * FROM sak_sessions WHERE owner_id=? AND id=?", Db::session, ownerKey(owner), id)
					.stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
		}

		Session create(String owner, String title, String agent) throws SQLException {
			return create(owner, title, agent, "", "none");
		}

		Session create(String owner, String title, String agent, String model, String reasoningLevel) throws SQLException {
			String id = UUID.randomUUID().toString();
			update("""
					INSERT INTO sak_sessions(id,owner_id,title,agent_id,updated_at,model,reasoning_level)
					VALUES(?,?,?,?,?,?,?)
					""", id, ownerKey(owner), title, agent, System.currentTimeMillis(), model, reasoningLevel);
			return owned(owner, id);
		}

		void updateSelection(String id, String model, String reasoningLevel) throws SQLException {
			update("UPDATE sak_sessions SET model=?, reasoning_level=? WHERE id=?", model, reasoningLevel, id);
		}

		String preference(String owner) throws SQLException {
			return query("SELECT reasoning_level FROM sak_preferences WHERE owner_id=?", rs -> rs.getString(1),
					ownerKey(owner)).stream().findFirst().orElse("none");
		}

		void setPreference(String owner, String reasoningLevel) throws SQLException {
			String key = ownerKey(owner);
			int updated = update("UPDATE sak_preferences SET reasoning_level=? WHERE owner_id=?", reasoningLevel, key);
			if (updated == 0) {
				update("INSERT INTO sak_preferences(owner_id,reasoning_level) VALUES(?,?)", key, reasoningLevel);
			}
		}

		String status(String id) throws SQLException {
			return query("SELECT status FROM sak_sessions WHERE id=?", rs -> rs.getString(1), id).stream().findFirst()
					.orElse(null);
		}

		void status(String id, String status) throws SQLException {
			update("UPDATE sak_sessions SET status=?, updated_at=? WHERE id=?", status, System.currentTimeMillis(), id);
		}

		void emit(Turn turn, String type, Map<String, Object> data) throws SQLException {
			String id = turn.sessionId();
			long seq = query("SELECT event_no FROM sak_sessions WHERE id=?", rs -> rs.getLong(1), id).get(0) + 1;
			update("INSERT INTO sak_events(session_id,seq,payload) VALUES(?,?,?)", id, seq,
					JSON.writeValueAsString(new Event(seq, type, turn.id(), data)));
			update("UPDATE sak_sessions SET event_no=?, updated_at=? WHERE id=?", seq, System.currentTimeMillis(), id);
		}

		List<Event> events(String id, long after) throws SQLException {
			return query("SELECT payload FROM sak_events WHERE session_id=? AND seq>? ORDER BY seq LIMIT 128",
					rs -> JSON.readValue(rs.getString(1), Event.class), id, after);
		}

		List<Event> allEvents(String sessionId) throws SQLException {
			return query("SELECT payload FROM sak_events WHERE session_id=? ORDER BY seq",
					rs -> JSON.readValue(rs.getString(1), Event.class), sessionId);
		}

		void insertEvent(String sessionId, long seq, Event event) throws SQLException {
			update("INSERT INTO sak_events(session_id,seq,payload) VALUES(?,?,?)", sessionId, seq,
					JSON.writeValueAsString(event));
		}

		List<TurnRow> doneTurns(String sessionId, long endSeq) throws SQLException {
			return query("""
					SELECT id,client_id,seq,state,payload,prompt,result FROM sak_turns
					WHERE session_id=? AND seq<=? AND state='done' ORDER BY seq LIMIT 1001
					""", rs -> new TurnRow(rs.getString("id"), rs.getString("client_id"), rs.getLong("seq"),
							rs.getString("state"), rs.getString("payload"), rs.getString("prompt"),
							rs.getString("result")), sessionId, endSeq);
		}

		void copyTurn(TurnRow source, String id, String sessionId) throws SQLException {
			update("""
					INSERT INTO sak_turns(id,session_id,client_id,seq,state,payload,prompt,result)
					VALUES(?,?,?,?,?,?,?,?)
					""", id, sessionId, source.clientId(), source.seq(), source.state(), source.payload(),
					source.prompt(), source.result());
		}

		void syncEvents(String id, long eventNo) throws SQLException {
			update("UPDATE sak_sessions SET event_no=?, updated_at=? WHERE id=?", eventNo,
					System.currentTimeMillis(), id);
		}

		void deleteTurnsFrom(String sessionId, long seq) throws SQLException {
			update("DELETE FROM sak_turns WHERE session_id=? AND seq>=?", sessionId, seq);
		}

		int deleteQueuedTurn(String sessionId, String turnId) throws SQLException {
			return update("DELETE FROM sak_turns WHERE session_id=? AND id=? AND state='queued'", sessionId, turnId);
		}

		void rewriteEvents(String sessionId, List<Event> events) throws SQLException {
			update("DELETE FROM sak_events WHERE session_id=?", sessionId);
			long eventNo = 0;
			for (Event event : events) {
				eventNo++;
				insertEvent(sessionId, eventNo, new Event(eventNo, event.type(), event.turnId(), event.data()));
			}
			update("UPDATE sak_sessions SET event_no=? WHERE id=?", eventNo, sessionId);
		}

		Turn insert(Session session, SessionInput input) throws SQLException {
			Turn turn = new Turn(UUID.randomUUID().toString(), session.id(), "queued", input, "");
			long eventNo = query("SELECT event_no FROM sak_sessions WHERE id=?", rs -> rs.getLong(1), session.id())
					.get(0);
			long nextSeq = query("SELECT COALESCE(MAX(seq),-1)+1 FROM sak_turns WHERE session_id=?",
					rs -> rs.getLong(1), session.id()).get(0);
			update("""
					INSERT INTO sak_turns(id,session_id,client_id,seq,payload,prompt)
					VALUES(?,?,?,?,?,?)
					""", turn.id(), session.id(), input.clientMessageId(), Math.max(eventNo, nextSeq),
					JSON.writeValueAsString(input), input.message());
			emit(turn, "queued", Map.of("text", input.message(), "skill", input.skill(), "mode", input.mode(),
					"model", input.model(), "reasoningLevel", input.reasoningLevel(),
					"attachments", input.attachments()));
			return turn;
		}

		void finish(Turn turn, String type, String text) throws SQLException {
			update("UPDATE sak_turns SET state=?,result=? WHERE id=?", type, text, turn.id());
			emit(turn, type, Map.of("text", "cancelled".equals(type) ? "" : text));
			status(turn.sessionId(), "error".equals(type) ? "error" : "idle");
		}
	}

}
