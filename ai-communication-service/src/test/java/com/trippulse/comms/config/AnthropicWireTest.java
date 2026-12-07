package com.trippulse.comms.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import com.trippulse.comms.TestFacts;
import com.trippulse.comms.adapter.out.ai.SpringAiMessageDrafter;
import com.trippulse.comms.application.port.out.DraftUnparseableException;
import com.trippulse.comms.application.port.out.MessageDrafter.Drafted;
import com.trippulse.comms.domain.Draft;
import com.trippulse.comms.domain.FactSheet;
import com.trippulse.comms.domain.OutcomeStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.model.anthropic.autoconfigure.AnthropicChatAutoConfiguration;
import org.springframework.ai.model.tool.autoconfigure.ToolCallingAutoConfiguration;
import org.springframework.ai.retry.autoconfigure.SpringAiRetryAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The real Spring AI Anthropic client, auto-configured as in production, against a local stub of
 * the Messages API. No key and no network: this checks what goes over the wire and that a
 * response shaped like Claude Opus 5.5's (a thinking block before the text) is read correctly.
 */
class AnthropicWireTest {

    static final ObjectMapper JSON = new ObjectMapper();

    HttpServer server;
    final AtomicReference<JsonNode> lastRequest = new AtomicReference<>();
    final Map<String, String> lastHeaders = new ConcurrentHashMap<>();
    volatile int status = 200;
    volatile String responseBody;

    @BeforeEach
    void startStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            lastRequest.set(JSON.readTree(exchange.getRequestBody()));
            exchange.getRequestHeaders().forEach((k, v) -> lastHeaders.put(k.toLowerCase(), String.join(",", v)));
            byte[] body = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopStub() {
        server.stop(0);
    }

    ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AnthropicChatAutoConfiguration.class,
                        RestClientAutoConfiguration.class, SpringAiRetryAutoConfiguration.class,
                        ToolCallingAutoConfiguration.class))
                .withUserConfiguration(CommsConfig.Anthropic.class)
                .withPropertyValues(
                        "spring.ai.model.chat=anthropic",
                        "spring.ai.anthropic.api-key=test-key",
                        "spring.ai.anthropic.base-url=http://127.0.0.1:" + server.getAddress().getPort(),
                        "spring.ai.anthropic.chat.options.model=claude-opus-5-5",
                        "spring.ai.anthropic.chat.options.max-tokens=16000",
                        "spring.ai.retry.max-attempts=1");
    }

    static SpringAiMessageDrafter drafter(ChatModel model) {
        return new SpringAiMessageDrafter(model, "anthropic", "claude-opus-5-5",
                new ClassPathResource("prompts/system.st"), new ClassPathResource("prompts/user.st"));
    }

    static String messagesResponse(String stopReason, String text) {
        ObjectNode r = JSON.createObjectNode()
                .put("id", "msg_01").put("type", "message").put("role", "assistant").put("model", "claude-opus-5-5")
                .put("stop_reason", stopReason).putNull("stop_sequence");
        var content = r.putArray("content");
        content.addObject().put("type", "thinking").put("thinking", "").put("signature", "EuYBCkQYAiJA");
        if (text != null) {
            content.addObject().put("type", "text").put("text", text);
        }
        r.putObject("usage").put("input_tokens", 1450).put("output_tokens", 380);
        return r.toString();
    }

    static String draftJson(Draft d) throws Exception {
        ObjectNode n = JSON.createObjectNode()
                .put("customerSubject", d.customerSubject()).put("customerBody", d.customerBody())
                .put("agentHeadline", d.agentHeadline()).put("agentSummary", d.agentSummary());
        d.recommendedActions().forEach(n.putArray("recommendedActions")::add);
        return n.toString();
    }

    @Test
    void sendsOpus55AValidRequestAndReadsItsAnswerPastTheThinkingBlock() throws Exception {
        responseBody = messagesResponse("end_turn", draftJson(TestFacts.goodRebookedDraft()));
        FactSheet sheet = FactSheet.of(TestFacts.outcome(OutcomeStatus.REBOOKED));

        runner().run(ctx -> {
            Drafted drafted = drafter(ctx.getBean(ChatModel.class)).draft(sheet);

            assertThat(drafted.draft()).isEqualTo(TestFacts.goodRebookedDraft());
            assertThat(drafted.model()).isEqualTo("anthropic/claude-opus-5-5");
        });

        JsonNode request = lastRequest.get();
        assertThat(request.path("model").asText()).isEqualTo("claude-opus-5-5");
        assertThat(request.path("max_tokens").asInt()).isEqualTo(16000);
        // Opus 5.5 rejects sampling parameters with a 400; Spring AI would send temperature 0.8.
        assertThat(request.has("temperature")).isFalse();
        assertThat(request.has("top_p")).isFalse();
        assertThat(request.has("top_k")).isFalse();
        // Thinking is left to the model's adaptive default; "disabled" would be a 400 on Opus 5.5.
        assertThat(request.has("thinking")).isFalse();
        assertThat(request.path("system").asText()).contains("only source of truth");
        assertThat(request.path("messages").get(0).path("content").toString()).contains("Hotel Bellavista");
        assertThat(lastHeaders).containsEntry("x-api-key", "test-key").containsKey("anthropic-version");
    }

    @Test
    void withoutTheFixSpringAiWouldSendTemperature() throws Exception {
        responseBody = messagesResponse("end_turn", draftJson(TestFacts.goodRebookedDraft()));

        runner().withPropertyValues("trippulse.comms.llm.sampling-parameters=true").run(ctx ->
                drafter(ctx.getBean(ChatModel.class)).draft(FactSheet.of(TestFacts.outcome(OutcomeStatus.REBOOKED))));

        assertThat(lastRequest.get().path("temperature").asDouble()).isEqualTo(0.8);
    }

    @Test
    void aRefusalWithNoTextIsUnparseableNotAnOutage() {
        responseBody = messagesResponse("refusal", null);

        runner().run(ctx -> assertThatThrownBy(() -> drafter(ctx.getBean(ChatModel.class))
                .draft(FactSheet.of(TestFacts.outcome(OutcomeStatus.REJECTED))))
                .isInstanceOf(DraftUnparseableException.class)
                .hasMessageContaining("refusal"));
    }

    @Test
    void anOverloadedProviderSurfacesAsAnError() {
        status = 529;
        responseBody = "{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}";

        runner().run(ctx -> assertThatThrownBy(() -> drafter(ctx.getBean(ChatModel.class))
                .draft(FactSheet.of(TestFacts.outcome(OutcomeStatus.REJECTED))))
                .isNotInstanceOf(DraftUnparseableException.class));
    }
}
