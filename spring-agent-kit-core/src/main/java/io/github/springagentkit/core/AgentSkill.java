package io.github.springagentkit.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import org.springframework.core.io.Resource;

public record AgentSkill(String name, Resource resource, String description) {

	public static AgentSkill discover(String name, Resource resource) throws IOException {
		try (var reader = new BufferedReader(new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
			if ("---".equals(reader.readLine())) {
				for (int i = 0; i < 32; i++) {
					String line = reader.readLine();
					if (line == null || "---".equals(line)) {
						break;
					}
					if (line.startsWith("description:")) {
						return new AgentSkill(name, resource, AgentPrompts.excerpt(line.substring(12).strip(), 512));
					}
				}
			}
		}
		return new AgentSkill(name, resource, "");
	}

	public String load(String reference) throws IOException {
		Resource target = this.resource;
		if (reference != null && !reference.isBlank()) {
			if (!reference.matches("(references|templates)/[a-zA-Z0-9_-]{1,128}\\.(md|txt)")) {
				throw new IllegalArgumentException("Invalid skill reference");
			}
			target = this.resource.createRelative(reference);
			if (target.isFile()) {
				var root = this.resource.getFile().toPath().toRealPath().getParent();
				if (!target.getFile().toPath().toRealPath().startsWith(root)) {
					throw new IllegalArgumentException("Invalid skill reference");
				}
			}
		}
		try (var stream = target.getInputStream()) {
			byte[] bytes = stream.readNBytes(64001);
			if (bytes.length > 64000) {
				throw new IOException("Skill size exceeds 64000 bytes");
			}
			return new String(bytes, StandardCharsets.UTF_8);
		}
	}

}
