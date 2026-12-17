package io.github.springagentkit.ui;

import io.github.springagentkit.core.AgentAttachment;

/** Optional host PDF extractor. Implementations must enforce parser time, memory and page limits. */
@FunctionalInterface
public interface DocumentParser {

	String parsePdf(AgentAttachment attachment);

}
