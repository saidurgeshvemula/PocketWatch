package com.ET.ai.chat.service;

import com.ET.ai.chat.dto.ChatDTOs;
import com.ET.ai.chat.entity.AIChatMessage;
import com.ET.ai.chat.repository.AIChatRepository;
import com.ET.ai.client.OpenAIClient;
import com.ET.ai.dto.ChatMessage;
import com.ET.ai.insights.service.FinanceContextBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AIChatServiceTest {

    private static final Long USER = 1L;

    @Mock private OpenAIClient openAIClient;
    @Mock private AIChatRepository chatRepository;
    @Mock private FinanceContextBuilder contextBuilder;

    @Captor private ArgumentCaptor<List<ChatMessage>> messagesCaptor;
    @Captor private ArgumentCaptor<AIChatMessage> savedCaptor;

    @InjectMocks
    private AIChatService service;

    private static AIChatMessage history(long id, AIChatMessage.MessageRole role, String content, int minutesAgo) {
        return AIChatMessage.builder().id(id).userId(USER).role(role).content(content)
                .createdAt(LocalDateTime.now().minusMinutes(minutesAgo)).build();
    }

    @Test
    void shouldSendContextAndChronologicalHistoryThenPersistExchange() {
        when(contextBuilder.buildChatContext(USER, 7L)).thenReturn("FIN-CONTEXT");
        // Repository returns newest first
        when(chatRepository.findTop10ByUserIdOrderByCreatedAtDesc(USER)).thenReturn(new ArrayList<>(List.of(
                history(2, AIChatMessage.MessageRole.ASSISTANT, "You spent 500", 1),
                history(1, AIChatMessage.MessageRole.USER, "How much on food?", 2))));
        when(openAIClient.chat(messagesCaptor.capture(), eq(600))).thenReturn("Mostly Swiggy.");

        ChatDTOs.ChatResponse response = service.chat(USER, "Where did it go?", 7L);

        assertThat(response.userMessage()).isEqualTo("Where did it go?");
        assertThat(response.assistantReply()).isEqualTo("Mostly Swiggy.");

        List<ChatMessage> sent = messagesCaptor.getValue();
        assertThat(sent).extracting(ChatMessage::getRole)
                .containsExactly("system", "user", "assistant", "user");
        assertThat(sent.get(0).getContent()).contains("FIN-CONTEXT");
        assertThat(sent.get(1).getContent()).isEqualTo("How much on food?");
        assertThat(sent.get(3).getContent()).isEqualTo("Where did it go?");

        verify(chatRepository, times(2)).save(savedCaptor.capture());
        List<AIChatMessage> saved = savedCaptor.getAllValues();
        assertThat(saved).extracting(AIChatMessage::getRole)
                .containsExactly(AIChatMessage.MessageRole.USER, AIChatMessage.MessageRole.ASSISTANT);
        assertThat(saved).extracting(AIChatMessage::getUserId).containsOnly(USER);
        assertThat(saved.get(1).getContent()).isEqualTo("Mostly Swiggy.");
        assertThat(saved.get(1).getCreatedAt()).isAfter(saved.get(0).getCreatedAt());
    }

    @Test
    void shouldNotPersistAnythingWhenAiFails() {
        when(contextBuilder.buildChatContext(USER, null)).thenReturn("CTX");
        when(chatRepository.findTop10ByUserIdOrderByCreatedAtDesc(USER)).thenReturn(new ArrayList<>());
        when(openAIClient.chat(anyList(), anyInt())).thenThrow(new RuntimeException("AI provider call failed"));

        assertThatThrownBy(() -> service.chat(USER, "Hi", null)).isInstanceOf(RuntimeException.class);

        verify(chatRepository, never()).save(any());
    }

    @Test
    void shouldReturnHistoryForUser() {
        when(chatRepository.findByUserIdOrderByCreatedAtAsc(USER)).thenReturn(List.of(
                history(1, AIChatMessage.MessageRole.USER, "Hi", 2),
                history(2, AIChatMessage.MessageRole.ASSISTANT, "Hello", 1)));

        List<ChatDTOs.ChatHistoryItem> items = service.getHistory(USER);

        assertThat(items).extracting(ChatDTOs.ChatHistoryItem::role).containsExactly("USER", "ASSISTANT");
        assertThat(items).extracting(ChatDTOs.ChatHistoryItem::content).containsExactly("Hi", "Hello");
    }

    @Test
    void shouldClearOnlyRequestingUsersHistory() {
        service.clearHistory(USER);

        verify(chatRepository).deleteAllByUserId(USER);
    }
}
