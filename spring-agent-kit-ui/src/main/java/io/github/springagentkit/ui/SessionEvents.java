package io.github.springagentkit.ui;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

final class SessionEvents implements AutoCloseable {

	static final long BATCH_DELAY_MILLIS = 1;

	static final long ACTIVE_DELAY_MILLIS = 20;

	static final long IDLE_DELAY_MILLIS = 250;

	static final int HEARTBEAT_POLLS = 40;

	private final ScheduledExecutorService streams = Executors.newScheduledThreadPool(4);
	private final Set<SseEmitter> subscriptions = ConcurrentHashMap.newKeySet();
	private boolean shuttingDown;
	private final SessionStore store;

	SessionEvents(SessionStore store) {
		this.store = store;
	}

	synchronized SseEmitter subscribe(String owner, String id, long cursor) {
		store.transaction(db -> db.owned(owner, id));
		if (shuttingDown) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
		}
		if (subscriptions.size() >= 256) {
			throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
		}
		SseEmitter emitter = new SseEmitter(TimeUnit.MINUTES.toMillis(30));
		subscriptions.add(emitter);
		Runnable close = () -> subscriptions.remove(emitter);
		emitter.onCompletion(close);
		emitter.onTimeout(close);
		emitter.onError(error -> close.run());
		streams.execute(new Runnable() {
			long after = cursor;
			int idle;

			@Override
			public void run() {
				if (!subscriptions.contains(emitter)) {
					return;
				}
				try {
					var poll = store.transaction(db -> new Poll(db.events(id, after), db.status(id)));
					var batch = poll.events();
					for (var event : batch) {
						emitter.send(SseEmitter.event().id(Long.toString(event.id())).data(event));
						after = event.id();
					}
					if (!batch.isEmpty()) {
						idle = 0;
					}
					else if (isActive(poll.status())) {
						idle = 0;
					}
					else if (idle++ % HEARTBEAT_POLLS == 0) {
						emitter.send(SseEmitter.event().comment("heartbeat"));
					}
					streams.schedule(this, nextDelayMillis(!batch.isEmpty(), poll.status()), TimeUnit.MILLISECONDS);
				}
				catch (IOException | IllegalStateException ex) {
					close.run();
				}
				catch (RuntimeException ex) {
					close.run();
					emitter.completeWithError(ex);
				}
			}
		});
		return emitter;
	}

	private record Poll(List<SessionStore.Event> events, String status) {
	}

	static long nextDelayMillis(boolean hasEvents, String status) {
		if (hasEvents) {
			return BATCH_DELAY_MILLIS;
		}
		return isActive(status) ? ACTIVE_DELAY_MILLIS : IDLE_DELAY_MILLIS;
	}

	static boolean isActive(String status) {
		return "running".equals(status) || "waiting_user".equals(status);
	}

	@Override
	public synchronized void close() {
		shuttingDown = true;
		for (SseEmitter emitter : subscriptions) {
			emitter.complete();
		}
		subscriptions.clear();
		streams.shutdownNow();
	}

}
