package com.ET.fileingestion.parser;

import com.ET.ai.client.OpenAIClient;
import com.ET.fileingestion.dto.ParsedTransaction;
import com.ET.support.TestObjectMappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AITransactionExtractionServiceTest {

    private static final String ONE_TRANSACTION = """
            [{"date":"2024-01-05","description":"SWIGGY ORDER","amount":450.5,"type":"debit"}]
            """;

    @Mock
    private OpenAIClient openAIClient;

    private AITransactionExtractionService service;

    @BeforeEach
    void setUp() {
        service = new AITransactionExtractionService(openAIClient, TestObjectMappers.production());
    }

    private void aiReturns(String response) {
        when(openAIClient.chat(anyList(), anyInt())).thenReturn(response);
    }

    @Test
    void shouldReturnEmptyListWithoutCallingAiForBlankText() {
        assertThat(service.extract(null)).isEmpty();
        assertThat(service.extract("   \n  ")).isEmpty();
        verifyNoInteractions(openAIClient);
    }

    @Test
    void shouldParseValidAiResponse() {
        aiReturns(ONE_TRANSACTION);

        List<ParsedTransaction> result = service.extract("05/01/2024 SWIGGY ORDER 450.50 DR");

        assertThat(result).hasSize(1);
        ParsedTransaction tx = result.get(0);
        assertThat(tx.getTransactionDate()).isEqualTo(LocalDate.of(2024, 1, 5));
        assertThat(tx.getDescription()).isEqualTo("SWIGGY ORDER");
        assertThat(tx.getAmount()).isEqualByComparingTo("450.5");
        assertThat(tx.getRawType()).isEqualTo("DEBIT");
    }

    @Test
    void shouldParseResponseWrappedInMarkdownFence() {
        aiReturns("```json\n" + ONE_TRANSACTION + "\n```");

        assertThat(service.extract("some statement text")).hasSize(1);
    }

    @Test
    void shouldExtractArrayEmbeddedInExplanatoryText() {
        aiReturns("Here are the transactions:\n" + ONE_TRANSACTION + "\nLet me know if you need more.");

        assertThat(service.extract("some statement text")).hasSize(1);
    }

    @Test
    void shouldSalvageObjectsFromTruncatedJsonArray() {
        aiReturns("""
                [{"date":"2024-01-05","description":"A","amount":10,"type":"DEBIT"},
                 {"date":"2024-01-06","description":"B","amount":20,"type":"CREDIT"}
                """);

        List<ParsedTransaction> result = service.extract("some statement text");

        assertThat(result).extracting(ParsedTransaction::getDescription).containsExactly("A", "B");
    }

    @Test
    void shouldSkipIncompleteAndInvalidItemsAndNormaliseNegativeAmounts() {
        aiReturns("""
                [
                  {"date":"2024-01-05","description":"Valid","amount":100,"type":"DEBIT"},
                  {"date":"2024-01-05","description":"No amount","type":"DEBIT"},
                  {"date":"05/01/2024","description":"Non ISO date","amount":10,"type":"DEBIT"},
                  {"date":"2024-01-07","description":"Negative","amount":-99,"type":"credit"}
                ]
                """);

        List<ParsedTransaction> result = service.extract("some statement text");

        assertThat(result).extracting(ParsedTransaction::getDescription).containsExactly("Valid", "Negative");
        assertThat(result.get(1).getAmount()).isEqualByComparingTo("99");
        assertThat(result.get(1).getRawType()).isEqualTo("CREDIT");
    }

    @Test
    void shouldReturnEmptyListWhenAiFindsNoTransactions() {
        aiReturns("[]");

        assertThat(service.extract("Opening balance 1000.00")).isEmpty();
    }

    @Test
    void shouldFailWhenAiResponseIsNotJson() {
        aiReturns("Sorry, I cannot help with that.");

        assertThatThrownBy(() -> service.extract("some statement text"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("chunk 1/1")
                .hasMessageContaining("invalid transaction JSON");
        verify(openAIClient, times(1)).chat(anyList(), anyInt());
    }

    @Test
    void shouldFailWithoutRetryOnNonRetryableAiError() {
        when(openAIClient.chat(anyList(), anyInt()))
                .thenThrow(new RuntimeException("AI provider call failed: 401 Unauthorized"));

        assertThatThrownBy(() -> service.extract("some statement text"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("AI transaction extraction failed");
        verify(openAIClient, times(1)).chat(anyList(), anyInt());
    }

    @Test
    void shouldNotRetryTruncatedAiResponse() {
        when(openAIClient.chat(anyList(), anyInt()))
                .thenThrow(new OpenAIClient.AIResponseTooLongException("truncated"));

        assertThatThrownBy(() -> service.extract("some statement text"))
                .isInstanceOf(RuntimeException.class)
                .hasCauseInstanceOf(OpenAIClient.AIResponseTooLongException.class);
        verify(openAIClient, times(1)).chat(anyList(), anyInt());
    }

    /**
     * Note: the production retry path sleeps for (provider wait + 2s). Using a
     * provider wait of 0s keeps this test at ~2 seconds.
     */
    @Test
    void shouldRetryOnceOnRateLimitAndThenSucceed() {
        when(openAIClient.chat(anyList(), anyInt()))
                .thenThrow(new RuntimeException("429 Too Many Requests: Please try again in 0s"))
                .thenReturn(ONE_TRANSACTION);

        List<ParsedTransaction> result = service.extract("some statement text");

        assertThat(result).hasSize(1);
        verify(openAIClient, times(2)).chat(anyList(), anyInt());
    }

    @Test
    void shouldDeduplicateTransactionsRepeatedAcrossOverlappingChunks() {
        aiReturns(ONE_TRANSACTION);
        String line = "05/01/2024 SWIGGY ORDER 450.50 DR padding-padding-pad"; // 53 chars
        String text = (line + "\n").repeat(40); // ~2160 chars -> exactly 2 chunks of <=1200

        List<ParsedTransaction> result = service.extract(text);

        verify(openAIClient, times(2)).chat(anyList(), anyInt());
        assertThat(result).hasSize(1);
    }

    /**
     * KNOWN BUG: the global "seen" set used to drop chunk-overlap duplicates also
     * drops genuinely repeated transactions (e.g. two identical tea purchases on
     * the same day). TransactionNormalisationService explicitly preserves such
     * repeats, so the PDF path silently loses data the CSV path keeps.
     */
    @Test
    void shouldKeepIdenticalTransactionsReturnedWithinTheSameChunk() {
        aiReturns("""
                [
                  {"date":"2024-01-05","description":"TEA STALL","amount":20,"type":"DEBIT"},
                  {"date":"2024-01-05","description":"TEA STALL","amount":20,"type":"DEBIT"}
                ]
                """);

        assertThat(service.extract("two tea purchases")).hasSize(1);
    }
}
