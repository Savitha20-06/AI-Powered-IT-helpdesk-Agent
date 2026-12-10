package com.helpdesk.itagent.rag;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.helpdesk.itagent.config.AppProperties;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;

class LlmServiceTest {

    private static final String GROQ_URL = "https://api.groq.com/openai/v1";
    private static final String MODEL = "llama-3.3-70b-versatile";

    @Test
    void sendsExistingJsonPromptToGroqAndParsesTheResponse() throws Exception {
        AppProperties properties = groqProperties("test-groq-key");
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
        ObjectMapper objectMapper = new ObjectMapper();
        LlmService llmService = new LlmService(properties, restClientBuilder.build(), objectMapper);
        List<RetrievedChunk> chunks = List.of(
                new RetrievedChunk("Use the approved VPN guide.", "vpn-guide.txt", 0.9, 1L));
        String decisionJson = """
                {
                  "answer": "Follow the approved VPN guide.",
                  "sufficientKnowledge": true,
                  "category": "VPN",
                  "priority": "HIGH",
                  "confidence": 0.9,
                  "summary": "VPN does not connect",
                  "symptoms": "VPN does not connect",
                  "troubleshootingAttempted": "Restarted the VPN client"
                }
                """;
        String responseJson = objectMapper.writeValueAsString(Map.of(
                "choices", List.of(Map.of("message", Map.of("content", decisionJson)))));

        server.expect(requestTo(GROQ_URL + "/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-groq-key"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string(containsString(MODEL)))
                .andExpect(content().string(containsString("json_object")))
                .andExpect(content().string(containsString("Use the approved VPN guide.")))
                .andRespond(withSuccess(responseJson, MediaType.APPLICATION_JSON));

        AiDecision decision = llmService.answer("VPN does not connect", chunks, true);

        server.verify();
        assertThat(decision.sufficientKnowledge()).isTrue();
        assertThat(decision.answer()).isEqualTo("Follow the approved VPN guide.");
        assertThat(decision.category().name()).isEqualTo("VPN");
    }

    @Test
    void usesGroundedExtractiveFallbackWhenGroqIsNotConfigured() {
        AppProperties properties = groqProperties("");
        LlmService llmService = new LlmService(properties, RestClient.builder().build(), new ObjectMapper());
        List<RetrievedChunk> chunks = List.of(
                new RetrievedChunk("Use the approved VPN guide.", "vpn-guide.txt", 0.9, 1L));

        AiDecision decision = llmService.answer("VPN does not connect", chunks, true);

        assertThat(decision.sufficientKnowledge()).isTrue();
        assertThat(decision.answer()).contains("Use the approved VPN guide.");
        assertThat(decision.answer()).contains("Source: vpn-guide.txt");
    }

    @Test
    void usesGroundedExtractiveFallbackWhenGroqRequestFails() {
        AppProperties properties = groqProperties("test-groq-key");
        RestClient.Builder restClientBuilder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
        LlmService llmService = new LlmService(properties, restClientBuilder.build(), new ObjectMapper());
        List<RetrievedChunk> chunks = List.of(
                new RetrievedChunk("Use the approved VPN guide.", "vpn-guide.txt", 0.9, 1L));
        server.expect(requestTo(GROQ_URL + "/chat/completions"))
                .andRespond(withServerError());

        AiDecision decision = llmService.answer("VPN does not connect", chunks, true);

        server.verify();
        assertThat(decision.sufficientKnowledge()).isTrue();
        assertThat(decision.answer()).contains("Use the approved VPN guide.");
        assertThat(decision.answer()).contains("Source: vpn-guide.txt");
    }

    private AppProperties groqProperties(String apiKey) {
        AppProperties properties = new AppProperties();
        properties.getGroq().setApiKey(apiKey);
        properties.getGroq().setBaseUrl(GROQ_URL);
        properties.getGroq().setChatModel(MODEL);
        return properties;
    }
}
