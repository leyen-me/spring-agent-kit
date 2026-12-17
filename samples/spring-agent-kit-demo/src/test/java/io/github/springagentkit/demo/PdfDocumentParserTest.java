package io.github.springagentkit.demo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import io.github.springagentkit.core.AgentAttachment;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfDocumentParserTest {

	private final PdfDocumentParser parser = new PdfDocumentParser();

	@Test
	void extractsTextFromGeneratedPdf() throws Exception {
		byte[] pdf = pdf(1, "Hello Agent Kit");
		String text = this.parser.parsePdf(attachment(pdf));
		assertThat(text).contains("Hello Agent Kit");
	}

	@Test
	void returnsNonBlankNoteWhenPdfHasNoText() throws Exception {
		String text = this.parser.parsePdf(attachment(emptyPdf()));
		assertThat(text).isEqualTo(PdfDocumentParser.EMPTY_TEXT_NOTE);
	}

	@Test
	void rejectsTooManyPages() throws Exception {
		byte[] pdf = pdf(PdfDocumentParser.MAX_PAGES + 1, "page");
		assertThatThrownBy(() -> this.parser.parsePdf(attachment(pdf)))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("maximum page limit");
	}

	@Test
	void truncatesLargeExtractedTextWithinEngineLimit() throws Exception {
		byte[] pdf = largePdf(PdfDocumentParser.MAX_PAGES > 10 ? 10 : 1);
		String text = this.parser.parsePdf(attachment(pdf));
		assertThat(text).endsWith(PdfDocumentParser.TRUNCATED_NOTE);
		assertThat(text.length()).isLessThanOrEqualTo(65536);
	}

	@Test
	void rejectsMissingData() {
		assertThatThrownBy(() -> this.parser.parsePdf(new AgentAttachment("a.pdf", "application/pdf", new byte[0])))
				.isInstanceOf(IllegalArgumentException.class);
	}

	private static AgentAttachment attachment(byte[] pdf) {
		return new AgentAttachment("sample.pdf", "application/pdf", pdf);
	}

	private static byte[] emptyPdf() throws IOException {
		try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			document.addPage(new PDPage());
			document.save(output);
			return output.toByteArray();
		}
	}

	private static byte[] pdf(int pages, String text) throws IOException {
		try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			PDFont font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
			for (int page = 0; page < pages; page++) {
				PDPage pdPage = new PDPage();
				document.addPage(pdPage);
				try (PDPageContentStream content = new PDPageContentStream(document, pdPage)) {
					content.beginText();
					content.setFont(font, 12);
					content.newLineAtOffset(50, 700);
					content.showText(text + " " + page);
					content.endText();
				}
			}
			document.save(output);
			return output.toByteArray();
		}
	}

	private static byte[] largePdf(int pages) throws IOException {
		try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			PDFont font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
			String line = "A".repeat(80);
			for (int page = 0; page < pages; page++) {
				PDPage pdPage = new PDPage();
				document.addPage(pdPage);
				try (PDPageContentStream content = new PDPageContentStream(document, pdPage)) {
					content.beginText();
					content.setFont(font, 8);
					content.newLineAtOffset(20, 760);
					for (int row = 0; row < 90; row++) {
						content.showText(line);
						content.newLineAtOffset(0, -8);
					}
					content.endText();
				}
			}
			document.save(output);
			return output.toByteArray();
		}
	}

}
