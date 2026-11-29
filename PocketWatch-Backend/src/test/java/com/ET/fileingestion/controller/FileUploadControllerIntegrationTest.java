package com.ET.fileingestion.controller;

import com.ET.fileingestion.entity.FileUpload;
import com.ET.fileingestion.service.AsyncFileProcessor;
import com.ET.support.AbstractIntegrationTest;
import com.ET.user.entity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Upload API tests. The background processor is mocked so no async work runs
 * against the shared test database; its behaviour is covered by AsyncFileProcessorTest.
 * FileIngestionService writes to "uploads/{userId}"; written files are removed afterwards.
 */
class FileUploadControllerIntegrationTest extends AbstractIntegrationTest {

    @MockitoBean
    private AsyncFileProcessor asyncFileProcessor;

    private User alice;
    private User bob;

    @BeforeEach
    void setUpUsers() {
        alice = createUser("alice@example.com", true);
        bob = createUser("bob@example.com", true);
    }

    @AfterEach
    void deleteUploadedFiles() throws IOException {
        for (User user : new User[]{alice, bob}) {
            Path dir = Paths.get("uploads", String.valueOf(user.getId()));
            if (Files.exists(dir)) {
                try (Stream<Path> paths = Files.walk(dir)) {
                    paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        }
    }

    private FileUpload storedUpload(Long userId) {
        return fileUploadRepository.save(FileUpload.builder()
                .userId(userId).originalFilename("statement.csv")
                .fileType(FileUpload.FileType.CSV).storagePath("uploads/none/statement.csv")
                .status(FileUpload.UploadStatus.COMPLETED).transactionsExtracted(12)
                .uploadedAt(LocalDateTime.now()).processedAt(LocalDateTime.now())
                .build());
    }

    @Test
    void shouldAcceptCsvUploadAndStartBackgroundProcessing() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "statement.csv", "text/csv",
                "Date,Description,Amount\n05/01/2024,Coffee,120.00\n".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/v1/uploads").file(file).header(AUTH, bearer(alice)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.fileType").value("CSV"))
                .andExpect(jsonPath("$.data.originalFilename").value("statement.csv"));

        verify(asyncFileProcessor).processFileAsync(anyLong());
    }

    @Test
    void shouldRejectUnsupportedAndEmptyFiles() throws Exception {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 0x0D, 'I', 'H', 'D', 'R'};

        mockMvc.perform(multipart("/api/v1/uploads")
                        .file(new MockMultipartFile("file", "photo.png", "image/png", png))
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Only CSV and PDF files are supported"));

        mockMvc.perform(multipart("/api/v1/uploads")
                        .file(new MockMultipartFile("file", "empty.csv", "text/csv", new byte[0]))
                        .header(AUTH, bearer(alice)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("File is empty"));

        verifyNoInteractions(asyncFileProcessor);
    }

    @Test
    void shouldRequireAuthenticationForUpload() throws Exception {
        mockMvc.perform(multipart("/api/v1/uploads")
                        .file(new MockMultipartFile("file", "s.csv", "text/csv", "a".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(asyncFileProcessor);
    }

    @Test
    void shouldExposeUploadStatusOnlyToOwner() throws Exception {
        FileUpload bobsUpload = storedUpload(bob.getId());

        mockMvc.perform(get("/api/v1/uploads/{id}/status", bobsUpload.getId()).header(AUTH, bearer(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.transactionsExtracted").value(12));

        mockMvc.perform(get("/api/v1/uploads/{id}/status", bobsUpload.getId()).header(AUTH, bearer(alice)))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldListOnlyOwnUploads() throws Exception {
        storedUpload(alice.getId());
        storedUpload(bob.getId());
        storedUpload(bob.getId());

        mockMvc.perform(get("/api/v1/uploads").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
    }
}
