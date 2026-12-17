package io.github.springagentkit.ui;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

@ConditionalOnBean(AgentUiAutoConfiguration.class)
@ControllerAdvice(assignableTypes = { SessionController.class, AgentUiController.class })
final class AgentRequestLimits extends RequestBodyAdviceAdapter {

	@Override
	public boolean supports(MethodParameter parameter, Type type, Class<? extends HttpMessageConverter<?>> converter) {
		return true;
	}

	@Override
	public HttpInputMessage beforeBodyRead(HttpInputMessage message, MethodParameter parameter, Type type,
			Class<? extends HttpMessageConverter<?>> converter) throws IOException {
		int limit = (type == SessionController.Archive.class ? 16 : 8) * 1024 * 1024;
		if (message.getHeaders().getContentLength() > limit) {
			throw new ResponseStatusException(HttpStatus.valueOf(413));
		}
		return new LimitedMessage(message.getHeaders(), new FilterInputStream(message.getBody()) {

			private int remaining = limit;

			private void consume(int count) {
				if (count > 0 && (remaining -= count) < 0) {
					throw new ResponseStatusException(HttpStatus.valueOf(413));
				}
			}

			@Override
			public int read() throws IOException {
				int value = super.read();
				consume(value < 0 ? 0 : 1);
				return value;
			}

			@Override
			public int read(byte[] buffer, int offset, int length) throws IOException {
				int count = super.read(buffer, offset, length);
				consume(count);
				return count;
			}
		});
	}

	private record LimitedMessage(HttpHeaders headers, InputStream body) implements HttpInputMessage {

		@Override
		public HttpHeaders getHeaders() {
			return this.headers;
		}

		@Override
		public InputStream getBody() {
			return this.body;
		}

	}

}
