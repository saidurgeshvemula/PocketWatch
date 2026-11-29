package com.ET.ai.insights.service;

import com.ET.ai.client.OpenAIClient;
import com.ET.ai.dto.ChatMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AIInsightsServiceTest {

    @Mock private OpenAIClient openAIClient;
    @Mock private FinanceContextBuilder contextBuilder;

    @Captor
    private ArgumentCaptor<List<ChatMessage>> messagesCaptor;

    @InjectMocks
    private AIInsightsService service;

    @Test
    void shouldSendSelectedMonthAndAccountContextToAi() {
        when(contextBuilder.buildContext(1L, YearMonth.of(2024, 3), 7L)).thenReturn("CONTEXT-2024-03-ACC7");
        when(openAIClient.chat(messagesCaptor.capture(), eq(800))).thenReturn("1. Spend less on food.");

        String insights = service.generateInsights(1L, YearMonth.of(2024, 3), 7L);

        assertThat(insights).isEqualTo("1. Spend less on food.");
        List<ChatMessage> messages = messagesCaptor.getValue();
        assertThat(messages).hasSize(2);
        assertThat(messages.get(0).getRole()).isEqualTo("system");
        assertThat(messages.get(1).getRole()).isEqualTo("user");
        assertThat(messages.get(1).getContent()).startsWith("CONTEXT-2024-03-ACC7");
    }

    @Test
    void shouldPropagateAiFailure() {
        when(contextBuilder.buildContext(1L, YearMonth.of(2024, 3), null)).thenReturn("CTX");
        when(openAIClient.chat(anyList(), anyInt())).thenThrow(new RuntimeException("AI provider call failed"));

        assertThatThrownBy(() -> service.generateInsights(1L, YearMonth.of(2024, 3), null))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("AI provider call failed");
    }
}
