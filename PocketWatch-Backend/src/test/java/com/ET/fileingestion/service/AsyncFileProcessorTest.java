package com.ET.fileingestion.service;

import com.ET.categorization.engine.CategorizationEngine;
import com.ET.exception.ResourceNotFoundException;
import com.ET.fileingestion.dto.ParsedTransaction;
import com.ET.fileingestion.entity.FileUpload;
import com.ET.fileingestion.parser.AITransactionExtractionService;
import com.ET.fileingestion.parser.CsvParser;
import com.ET.fileingestion.parser.PiiMasker;
import com.ET.fileingestion.parser.StatementTextExtractor;
import com.ET.fileingestion.repository.FileUploadRepository;
import com.ET.transaction.entity.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AsyncFileProcessorTest {

    @TempDir
    Path tempDir;

    @Mock private FileUploadRepository fileUploadRepository;
    @Mock private CsvParser csvParser;
    @Mock private StatementTextExtractor textExtractor;
    @Mock private PiiMasker piiMasker;
    @Mock private AITransactionExtractionService aiExtractionService;
    @Mock private TransactionNormalisationService normalisationService;
    @Mock private CategorizationEngine categorizationEngine;

    private AsyncFileProcessor processor;

    @BeforeEach
    void setUp() {
        processor = new AsyncFileProcessor(fileUploadRepository, csvParser, textExtractor, piiMasker,
                aiExtractionService, normalisationService, categorizationEngine);
    }

    private FileUpload upload(FileUpload.FileType type, Path storedFile) {
        return FileUpload.builder()
                .id(5L).userId(1L).bankAccountId(3L)
                .originalFilename(storedFile.getFileName().toString())
                .fileType(type).storagePath(storedFile.toString())
                .status(FileUpload.UploadStatus.PENDING)
                .uploadedAt(LocalDateTime.now())
                .build();
    }

    private static ParsedTransaction parsedRow() {
        return ParsedTransaction.builder()
                .transactionDate(LocalDate.of(2024, 1, 5)).description("Coffee")
                .amount(new BigDecimal("120.00")).rawType("DR").build();
    }

    @Test
    void shouldProcessCsvAndMarkUploadCompleted() throws Exception {
        Path file = Files.writeString(tempDir.resolve("statement.csv"), "Date,Description,Amount\n");
        FileUpload upload = upload(FileUpload.FileType.CSV, file);
        List<ParsedTransaction> parsed = List.of(parsedRow(), parsedRow());
        List<Transaction> normalised = List.of(Transaction.builder().userId(1L).build(),
                Transaction.builder().userId(1L).build());
        when(fileUploadRepository.findById(5L)).thenReturn(Optional.of(upload));
        when(csvParser.parse(any(InputStream.class))).thenReturn(parsed);
        when(normalisationService.normalise(parsed, 1L, 5L, 3L)).thenReturn(normalised);

        processor.processFileAsync(5L);

        assertThat(upload.getStatus()).isEqualTo(FileUpload.UploadStatus.COMPLETED);
        assertThat(upload.getTransactionsExtracted()).isEqualTo(2);
        assertThat(upload.getErrorMessage()).isNull();
        assertThat(upload.getProcessedAt()).isNotNull();
        verify(categorizationEngine).categorizeAndSave(normalised);
        verifyNoInteractions(aiExtractionService);
        assertThat(file).doesNotExist();
    }

    @Test
    void shouldFallBackToMaskedAiExtractionWhenCsvFormatIsUnrecognised() throws Exception {
        Path file = Files.writeString(tempDir.resolve("odd.csv"), "weird,layout\n1,2\n");
        FileUpload upload = upload(FileUpload.FileType.CSV, file);
        List<ParsedTransaction> aiParsed = List.of(parsedRow());
        when(fileUploadRepository.findById(5L)).thenReturn(Optional.of(upload));
        when(csvParser.parse(any(InputStream.class))).thenReturn(List.of());
        when(textExtractor.extract(any(InputStream.class), eq(FileUpload.FileType.CSV))).thenReturn("raw 9876543210");
        when(piiMasker.mask("raw 9876543210")).thenReturn("raw [PHONE]");
        when(aiExtractionService.extract("raw [PHONE]")).thenReturn(aiParsed);
        when(normalisationService.normalise(aiParsed, 1L, 5L, 3L)).thenReturn(List.of());

        processor.processFileAsync(5L);

        verify(aiExtractionService).extract("raw [PHONE]");
        assertThat(upload.getStatus()).isEqualTo(FileUpload.UploadStatus.COMPLETED);
    }

    @Test
    void shouldSendPdfTextThroughPiiMaskingBeforeAi() throws Exception {
        Path file = Files.write(tempDir.resolve("statement.pdf"), new byte[]{1, 2, 3});
        FileUpload upload = upload(FileUpload.FileType.PDF, file);
        when(fileUploadRepository.findById(5L)).thenReturn(Optional.of(upload));
        when(textExtractor.extract(any(InputStream.class), eq(FileUpload.FileType.PDF))).thenReturn("pdf text");
        when(piiMasker.mask("pdf text")).thenReturn("masked text");
        when(aiExtractionService.extract("masked text")).thenReturn(List.of());
        when(normalisationService.normalise(anyList(), eq(1L), eq(5L), eq(3L))).thenReturn(List.of());

        processor.processFileAsync(5L);

        verifyNoInteractions(csvParser);
        verify(aiExtractionService).extract("masked text");
        assertThat(upload.getStatus()).isEqualTo(FileUpload.UploadStatus.COMPLETED);
        assertThat(upload.getTransactionsExtracted()).isZero();
    }

    @Test
    void shouldMarkUploadFailedAndDeleteFileWhenExtractionFails() throws Exception {
        Path file = Files.write(tempDir.resolve("statement.pdf"), new byte[]{1, 2, 3});
        FileUpload upload = upload(FileUpload.FileType.PDF, file);
        when(fileUploadRepository.findById(5L)).thenReturn(Optional.of(upload));
        when(textExtractor.extract(any(InputStream.class), eq(FileUpload.FileType.PDF))).thenReturn("pdf text");
        when(piiMasker.mask("pdf text")).thenReturn("masked text");
        when(aiExtractionService.extract("masked text")).thenThrow(new RuntimeException("AI provider down"));

        processor.processFileAsync(5L);

        assertThat(upload.getStatus()).isEqualTo(FileUpload.UploadStatus.FAILED);
        assertThat(upload.getErrorMessage()).isEqualTo("AI provider down");
        assertThat(upload.getProcessedAt()).isNotNull();
        verify(categorizationEngine, never()).categorizeAndSave(anyList());
        assertThat(file).doesNotExist();
    }

    @Test
    void shouldThrowWhenUploadDoesNotExist() {
        when(fileUploadRepository.findById(404L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> processor.processFileAsync(404L))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
