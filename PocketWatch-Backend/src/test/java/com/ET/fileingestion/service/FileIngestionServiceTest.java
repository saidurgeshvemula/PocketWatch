package com.ET.fileingestion.service;

import com.ET.exception.BusinessException;
import com.ET.exception.ResourceNotFoundException;
import com.ET.fileingestion.dto.FileUploadResponse;
import com.ET.fileingestion.entity.FileUpload;
import com.ET.fileingestion.repository.FileUploadRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * FileIngestionService writes to the hard-coded relative directory "uploads/{userId}".
 * Tests that reach the disk use a dedicated user id and delete that directory afterwards.
 */
@ExtendWith(MockitoExtension.class)
class FileIngestionServiceTest {

    private static final Long TEST_USER = 987_654_321L;
    private static final Path TEST_USER_DIR = Paths.get("uploads", String.valueOf(TEST_USER));

    @Mock private FileUploadRepository fileUploadRepository;
    @Mock private AsyncFileProcessor asyncFileProcessor;

    @InjectMocks
    private FileIngestionService service;

    @AfterEach
    void deleteWrittenFiles() throws IOException {
        if (Files.exists(TEST_USER_DIR)) {
            try (Stream<Path> paths = Files.walk(TEST_USER_DIR)) {
                paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private void saveAssignsId() {
        when(fileUploadRepository.save(any(FileUpload.class))).thenAnswer(inv -> {
            FileUpload u = inv.getArgument(0);
            u.setId(55L);
            return u;
        });
    }

    @Test
    void shouldStoreCsvUploadAsPendingAndStartAsyncProcessing() {
        saveAssignsId();
        MockMultipartFile file = new MockMultipartFile("file", "statement.csv", "text/csv",
                "Date,Description,Amount\n05/01/2024,Coffee,120.00\n".getBytes(StandardCharsets.UTF_8));

        FileUploadResponse response = service.upload(file, TEST_USER, 10L);

        assertThat(response.id()).isEqualTo(55L);
        assertThat(response.status()).isEqualTo("PENDING");
        assertThat(response.fileType()).isEqualTo("CSV");

        ArgumentCaptor<FileUpload> captor = ArgumentCaptor.forClass(FileUpload.class);
        verify(fileUploadRepository).save(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo(TEST_USER);
        assertThat(captor.getValue().getBankAccountId()).isEqualTo(10L);
        assertThat(Paths.get(captor.getValue().getStoragePath())).exists();

        verify(asyncFileProcessor).processFileAsync(55L);
    }

    @Test
    void shouldDetectPdfUploads() {
        saveAssignsId();
        MockMultipartFile file = new MockMultipartFile("file", "statement.pdf", "application/pdf",
                "%PDF-1.4\n%fake body\n".getBytes(StandardCharsets.US_ASCII));

        assertThat(service.upload(file, TEST_USER, null).fileType()).isEqualTo("PDF");
    }

    @Test
    void shouldRejectEmptyFile() {
        MockMultipartFile empty = new MockMultipartFile("file", "statement.csv", "text/csv", new byte[0]);

        assertThatThrownBy(() -> service.upload(empty, TEST_USER, null))
                .isInstanceOf(BusinessException.class)
                .hasMessage("File is empty");
        verifyNoInteractions(fileUploadRepository, asyncFileProcessor);
    }

    @Test
    void shouldRejectUnsupportedFileType() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 0x0D, 'I', 'H', 'D', 'R'};
        MockMultipartFile image = new MockMultipartFile("file", "photo.png", "image/png", png);

        assertThatThrownBy(() -> service.upload(image, TEST_USER, null))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Only CSV and PDF files are supported");
        verifyNoInteractions(fileUploadRepository, asyncFileProcessor);
        assertThat(TEST_USER_DIR).doesNotExist();
    }

    @Test
    void shouldRejectFilesLargerThanTenMegabytes() {
        MockMultipartFile huge = new MockMultipartFile("file", "big.csv", "text/csv",
                new byte[10 * 1024 * 1024 + 1]);

        assertThatThrownBy(() -> service.upload(huge, TEST_USER, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("10MB");
        verifyNoInteractions(fileUploadRepository, asyncFileProcessor);
    }

    @Test
    void shouldNotExposeAnotherUsersUploadStatus() {
        when(fileUploadRepository.findByIdAndUserId(55L, 2L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getStatus(55L, 2L))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
