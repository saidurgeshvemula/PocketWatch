package com.ET.categorization.ai;

import com.ET.ai.client.OpenAIClient;
import com.ET.ai.dto.ChatMessage;
import com.ET.categorization.dto.CategorizationResult;
import com.ET.categorization.dto.CategorizationSource;
import com.ET.categorization.dto.ExtractedMerchantInfo;
import com.ET.categorization.dto.PaymentMode;
import com.ET.category.entity.Category;
import com.ET.category.repository.CategoryRepository;
import com.ET.support.TestObjectMappers;
import com.ET.transaction.entity.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * NOTE: AICategorizationStrategy unconditionally sleeps 2s after every AI sub-batch
 * (hard-coded Thread.sleep), so each test that reaches the AI call takes ~2s.
 * The number of such tests is intentionally kept small.
 */
@ExtendWith(MockitoExtension.class)
class AICategorizationStrategyTest {

    @Mock private OpenAIClient openAIClient;
    @Mock private CategoryRepository categoryRepository;

    @Captor
    private ArgumentCaptor<List<ChatMessage>> messagesCaptor;

    private AICategorizationStrategy strategy;

    @BeforeEach
    void setUp() {
        strategy = new AICategorizationStrategy(openAIClient, categoryRepository, TestObjectMappers.production());
        lenient().when(categoryRepository.findAll()).thenReturn(List.of(
                Category.builder().id(2L).name("Food & Dining").build(),
                Category.builder().id(3L).name("Shopping").build(),
                Category.builder().id(99L).name("Other").build()));
    }

    private static ExtractedMerchantInfo upiSwiggy() {
        return new ExtractedMerchantInfo("UPI/DR/1234567/SWIGGY", "UPI/DR/ /SWIGGY", "SWIGGY",
                PaymentMode.UPI, "YES", Transaction.TransactionType.DEBIT, true);
    }

    private static ExtractedMerchantInfo unstructured() {
        return new ExtractedMerchantInfo("Misc charges XYZ", "Misc charges XYZ", null,
                PaymentMode.UNKNOWN, null, null, false);
    }

    @Test
    void shouldMapAiResponseToCategoriesAndSendMerchantContext() {
        when(openAIClient.chat(messagesCaptor.capture(), anyInt())).thenReturn("""
                ```json
                [
                  {"id":0,"merchant":" Swiggy ","category":"food & dining","confidence":150,"reason":"Food delivery"},
                  {"id":1,"merchant":"","category":"Shopping","confidence":-5}
                ]
                ```
                """);

        Map<Integer, CategorizationResult> results =
                strategy.categorizeBatch(Map.of(0, upiSwiggy(), 1, unstructured()));

        CategorizationResult swiggy = results.get(0);
        assertThat(swiggy.categoryId()).isEqualTo(2L);
        assertThat(swiggy.confidence()).isEqualTo(100);
        assertThat(swiggy.merchantName()).isEqualTo("Swiggy");
        assertThat(swiggy.reason()).isEqualTo("Food delivery");
        assertThat(swiggy.source()).isEqualTo(CategorizationSource.AI);

        CategorizationResult other = results.get(1);
        assertThat(other.categoryId()).isEqualTo(3L);
        assertThat(other.confidence()).isZero();
        assertThat(other.merchantName()).isNull();
        assertThat(other.reason()).isEqualTo("AI categorization");

        String userPrompt = messagesCaptor.getValue().get(1).getContent();
        assertThat(userPrompt).contains("\"merchant\":\"SWIGGY\"")
                .contains("\"paymentMode\":\"UPI\"")
                // No extracted merchant -> cleaned description is sent instead
                .contains("\"merchant\":\"Misc charges XYZ\"");
    }

    @Test
    void shouldMapUnknownAiCategoryToOtherId() {
        when(openAIClient.chat(anyList(), anyInt()))
                .thenReturn("[{\"id\":0,\"category\":\"Crypto\",\"confidence\":70}]");

        Map<Integer, CategorizationResult> results = strategy.categorizeBatch(Map.of(0, unstructured()));

        assertThat(results.get(0).categoryId()).isEqualTo(99L);
    }

    @Test
    void shouldReturnNoResultsForMalformedAiResponse() {
        when(openAIClient.chat(anyList(), anyInt())).thenReturn("I think this is food?");

        assertThat(strategy.categorizeBatch(Map.of(0, unstructured()))).isEmpty();
    }

    @Test
    void shouldReturnNoResultsWhenAiCallFails() {
        when(openAIClient.chat(anyList(), anyInt())).thenThrow(new RuntimeException("AI provider call failed"));

        assertThat(strategy.categorizeBatch(Map.of(0, unstructured()))).isEmpty();
    }

    @Test
    void shouldRetryAfterRateLimitUsingRetryAfterHeader() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Retry-After", "0");
        HttpClientErrorException tooManyRequests = HttpClientErrorException.create(
                HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", headers, new byte[0], StandardCharsets.UTF_8);
        when(openAIClient.chat(anyList(), anyInt()))
                .thenThrow(tooManyRequests)
                .thenReturn("[{\"id\":0,\"category\":\"Shopping\",\"confidence\":80}]");

        Map<Integer, CategorizationResult> results = strategy.categorizeBatch(Map.of(0, unstructured()));

        assertThat(results.get(0).categoryId()).isEqualTo(3L);
        verify(openAIClient, times(2)).chat(anyList(), anyInt());
    }

    @Test
    void shouldNotCallAiForEmptyBatch() {
        assertThat(strategy.categorizeBatch(Map.of())).isEmpty();
        verifyNoInteractions(openAIClient);
    }
}
