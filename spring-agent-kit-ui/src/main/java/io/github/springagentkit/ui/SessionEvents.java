package io.github.springagentkit.ui;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

final class SessionEvents implements AutoCloseable {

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
					var batch = store.transaction(db -> db.events(id, after));
					for (var event : batch) {
						emitter.send(SseEmitter.event().id(Long.toString(event.id())).data(event));
						after = event.id();
					}
					if (batch.isEmpty()) {
						if (idle++ % 40 == 0) {
							emitter.send(SseEmitter.event().comment("heartbeat"));
						}
					}
					else {
						idle = 0;
					}
					streams.schedule(this, batch.isEmpty() ? 250 : 10, TimeUnit.MILLISECONDS);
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
