package com.ET.fileingestion.parser;

import com.ET.exception.BusinessException;
import com.ET.fileingestion.entity.FileUpload;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StatementTextExtractorTest {

    private final StatementTextExtractor extractor = new StatementTextExtractor();

    private static byte[] pdfWithText(String text) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            if (text != null) {
                try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    content.newLineAtOffset(50, 700);
                    content.showText(text);
                    content.endText();
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void shouldExtractTextFromValidPdf() throws IOException {
        byte[] pdf = pdfWithText("05/01/2024 SWIGGY ORDER 450.00 DR");

        String text = extractor.extract(new ByteArrayInputStream(pdf), FileUpload.FileType.PDF);

        assertThat(text).contains("SWIGGY ORDER").contains("450.00");
    }

    @Test
    void shouldReturnBlankTextForPdfWithoutContent() throws IOException {
        byte[] pdf = pdfWithText(null);

        assertThat(extractor.extract(new ByteArrayInputStream(pdf), FileUpload.FileType.PDF)).isBlank();
    }

    @Test
    void shouldRejectCorruptPdf() {
        byte[] garbage = "this is not a pdf".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> extractor.extract(new ByteArrayInputStream(garbage), FileUpload.FileType.PDF))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Failed to extract text");
    }

    @Test
    void shouldReturnCsvContentAsUtf8Text() {
        String csv = "Date,Description,Amount\n05/01/2024,Café,120.00\n";

        String text = extractor.extract(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), FileUpload.FileType.CSV);

        assertThat(text).isEqualTo(csv);
    }
}
