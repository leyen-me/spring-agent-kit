package io.github.springagentkit.core;

public record SkillInfo(String name, String description) {

	public SkillInfo {
		name = name == null ? "" : name.strip();
		if (!name.matches("[a-zA-Z0-9_-]{1,128}")) {
			throw new IllegalArgumentException("Invalid skill name");
		}
		description = description == null ? "" : description.strip();
	}

}
