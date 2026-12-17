package io.github.springagentkit.demo;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import io.github.springagentkit.core.AgentAttachment;
import io.github.springagentkit.ui.DocumentParser;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import org.springframework.stereotype.Component;

@Component
public final class PdfDocumentParser implements DocumentParser {

	static final int MAX_PAGES = 50;

	static final int MAX_CHARS = 60_000;

	static final long TIMEOUT_SECONDS = 10;

	static final long MAX_MAIN_MEMORY_BYTES = 32L * 1024 * 1024;

	static final String EMPTY_TEXT_NOTE = "[PDF 未提取到可复制文本]";

	static final String TRUNCATED_NOTE = "\n\n[内容已截断]";

	@Override
	public String parsePdf(AgentAttachment attachment) {
		if (attachment == null || attachment.data() == null || attachment.data().length == 0) {
			throw new IllegalArgumentException("PDF attachment is empty");
		}
		byte[] data = attachment.data();
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
		try (var source = new RandomAccessReadBuffer(data);
				PDDocument document = Loader.loadPDF(source,
						MemoryUsageSetting.setupMixed(MAX_MAIN_MEMORY_BYTES).streamCache)) {
			int pages = document.getNumberOfPages();
			if (pages > MAX_PAGES) {
				throw new IllegalArgumentException("PDF exceeds maximum page limit of " + MAX_PAGES);
			}
			PDFTextStripper stripper = new PDFTextStripper();
			stripper.setSortByPosition(true);
			StringBuilder text = new StringBuilder();
			boolean truncated = false;
			for (int page = 1; page <= pages; page++) {
				if (System.nanoTime() >= deadline) {
					throw new IllegalArgumentException("PDF parsing exceeded time limit of " + TIMEOUT_SECONDS + " seconds");
				}
				stripper.setStartPage(page);
				stripper.setEndPage(page);
				String pageText = stripper.getText(document);
				if (pageText == null || pageText.isBlank()) {
					continue;
				}
				if (!text.isEmpty()) {
					if (text.length() >= MAX_CHARS) {
						truncated = true;
						break;
					}
					text.append('\n');
				}
				int remaining = MAX_CHARS - text.length();
				if (pageText.length() > remaining) {
					text.append(pageText, 0, Math.max(0, remaining));
					truncated = true;
					break;
				}
				text.append(pageText);
			}
			String result = text.toString().strip();
			if (result.isEmpty()) {
				return EMPTY_TEXT_NOTE;
			}
			return truncated ? result + TRUNCATED_NOTE : result;
		}
		catch (IOException ex) {
			throw new IllegalArgumentException("Unable to parse PDF", ex);
		}
	}

}
