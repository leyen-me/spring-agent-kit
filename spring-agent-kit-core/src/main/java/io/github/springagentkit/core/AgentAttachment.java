package io.github.springagentkit.core;

public record AgentAttachment(String name, String mimeType, byte[] data) {

	public AgentAttachment {
		data = data.clone();
	}

	@Override
	public byte[] data() {
		return this.data.clone();
	}

}
