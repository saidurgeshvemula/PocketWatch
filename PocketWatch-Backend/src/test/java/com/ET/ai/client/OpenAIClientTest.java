package com.ET.ai.client;

import com.ET.ai.dto.ChatMessage;
import com.ET.config.OpenAIProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Exercises the real HTTP integration against a mocked server (no network).
 * A fresh client per test avoids the client's 5s global request spacing.
 */
class OpenAIClientTest {

    private static final String URL = "https://ai.test/v1/chat/completions";
    private static final List<ChatMessage> MESSAGES =
            List.of(ChatMessage.system("You are helpful"), ChatMessage.user("hi"));

    private MockRestServiceServer server;
    private OpenAIClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        OpenAIProperties properties = new OpenAIProperties();
        properties.setApiKey("test-key");
        properties.setModel("test-model");
        properties.setUrl(URL);
        client = new OpenAIClient(builder.build(), properties, new ObjectMapper());
    }

    private static String completion(String content, String finishReason) {
        return """
                {"choices":[{"message":{"role":"assistant","content":%s},"finish_reason":"%s"}],
                 "usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}
                """.formatted(content == null ? "null" : "\"" + content + "\"", finishReason);
    }

    @Test
    void shouldSendConfiguredRequestAndReturnTrimmedContent() {
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-key"))
                .andExpect(jsonPath("$.model").value("test-model"))
                .andExpect(jsonPath("$.max_tokens").value(500))
                .andExpect(jsonPath("$.messages[1].role").value("user"))
                .andExpect(jsonPath("$.messages[1].content").value("hi"))
                .andRespond(withSuccess(completion("  Hello there  ", "stop"), MediaType.APPLICATION_JSON));

        assertThat(client.chat(MESSAGES, 500)).isEqualTo("Hello there");
        server.verify();
    }

    @Test
    void shouldThrowDedicatedExceptionWhenResponseIsTruncated() {
        server.expect(requestTo(URL))
                .andRespond(withSuccess(completion("[{\\\"partial", "length"), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.chat(MESSAGES, 100))
                .isInstanceOf(OpenAIClient.AIResponseTooLongException.class);
    }

    @Test
    void shouldFailWhenResponseHasNoChoices() {
        server.expect(requestTo(URL))
                .andRespond(withSuccess("{\"choices\":[]}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.chat(MESSAGES, 100))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("AI provider call failed");
    }

    @Test
    void shouldFailWhenMessageContentIsEmpty() {
        server.expect(requestTo(URL))
                .andRespond(withSuccess(completion(null, "stop"), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.chat(MESSAGES, 100))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("AI provider call failed");
    }

    @Test
    void shouldPropagateClientErrorsSuchAsInvalidApiKey() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> client.chat(MESSAGES, 100))
                .isInstanceOf(HttpClientErrorException.class)
                .satisfies(ex -> assertThat(((HttpClientErrorException) ex).getStatusCode().value()).isEqualTo(401));
    }

    @Test
    void shouldWrapServerErrors() {
        server.expect(requestTo(URL)).andRespond(withServerError());

        assertThatThrownBy(() -> client.chat(MESSAGES, 100))
                .isInstanceOf(RuntimeException.class)
                .isNotInstanceOf(HttpClientErrorException.class)
                .hasMessageContaining("AI provider call failed");
    }

    @Test
    void shouldRejectInvalidArgumentsWithoutCallingProvider() {
        assertThatThrownBy(() -> client.chat(List.of(), 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.chat(MESSAGES, 0)).isInstanceOf(IllegalArgumentException.class);
        server.verify();
    }
}
