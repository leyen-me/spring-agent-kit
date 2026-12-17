package io.github.springagentkit.demo.mcp;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DemoTaskManagerTest {

	@Test
	void submitRunsAsynchronouslyAndCompletesWithResult() throws Exception {
		try (var tasks = new DemoTaskManager()) {
			var submitted = tasks.submit(Duration.ofMillis(150), "demo");
			assertThat(submitted.id()).isNotBlank();
			assertThat(submitted.state()).isEqualTo("running");
			assertThat(submitted.label()).isEqualTo("demo");
			assertThat(submitted.progress()).isBetween(0, 99);

			var finished = tasks.waitFor(submitted.id(), Duration.ofSeconds(3));
			assertThat(finished.state()).isEqualTo("succeeded");
			assertThat(finished.progress()).isEqualTo(100);
			assertThat(finished.elapsedMillis()).isGreaterThanOrEqualTo(100);
			assertThat(finished.result()).contains("completed after", "Result:", "(demo)");
			assertThat(tasks.status(submitted.id()).state()).isEqualTo("succeeded");
			assertThat(tasks.cancel(submitted.id()).status()).isEqualTo(DemoTaskManager.CancelStatus.ALREADY_FINISHED);
		}
	}

	@Test
	void cancelsRunningTaskAndHandlesUnknownIds() throws Exception {
		try (var tasks = new DemoTaskManager()) {
			var submitted = tasks.submit(Duration.ofSeconds(5), "cancel-me");
			var cancelled = tasks.cancel(submitted.id());
			assertThat(cancelled.status()).isEqualTo(DemoTaskManager.CancelStatus.REQUESTED);
			assertThat(cancelled.task().state()).isEqualTo("cancelled");
			assertThat(tasks.status(submitted.id()).state()).isEqualTo("cancelled");
			assertThat(tasks.waitFor(submitted.id(), Duration.ofSeconds(1)).state()).isEqualTo("cancelled");
			assertThat(tasks.cancel(submitted.id()).status()).isEqualTo(DemoTaskManager.CancelStatus.ALREADY_FINISHED);

			assertThat(tasks.status("missing").state()).isEqualTo("unknown");
			assertThat(tasks.waitFor("missing", Duration.ofMillis(100)).state()).isEqualTo("unknown");
			var unknownCancel = tasks.cancel("missing");
			assertThat(unknownCancel.status()).isEqualTo(DemoTaskManager.CancelStatus.UNKNOWN);
			assertThat(unknownCancel.task().state()).isEqualTo("unknown");
		}
	}

	@Test
	void waitForIsBoundedAndRejectsInvalidArguments() throws Exception {
		try (var tasks = new DemoTaskManager()) {
			var submitted = tasks.submit(Duration.ofSeconds(5), "slow");
			long start = System.nanoTime();
			var snapshot = tasks.waitFor(submitted.id(), Duration.ofMillis(150));
			long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
			assertThat(snapshot.state()).isEqualTo("running");
			assertThat(elapsed).isGreaterThanOrEqualTo(100).isLessThan(1500);
			tasks.cancel(submitted.id());

			assertThatThrownBy(() -> tasks.submit(Duration.ZERO, "bad"))
					.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> tasks.submit(Duration.ofSeconds(1), "x".repeat(101)))
					.isInstanceOf(IllegalArgumentException.class);
		}
		var closed = new DemoTaskManager();
		closed.close();
		assertThatThrownBy(() -> closed.submit(Duration.ofSeconds(1), "late"))
				.isInstanceOf(IllegalStateException.class);
	}

}
