package com.trippulse.comms.adapter.out.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trippulse.comms.TestFacts;
import com.trippulse.comms.application.port.out.DraftUnparseableException;
import com.trippulse.comms.application.port.out.MessageDrafter.Drafted;
import com.trippulse.comms.domain.Draft;
import com.trippulse.comms.domain.FactSheet;
import com.trippulse.comms.domain.OutcomeStatus;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ClassPathResource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpringAiMessageDrafterTest {

    static final ObjectMapper JSON = new ObjectMapper();
    final FactSheet sheet = FactSheet.of(TestFacts.outcome(OutcomeStatus.REBOOKED, "it"));
    final List<Prompt> prompts = new ArrayList<>();

    SpringAiMessageDrafter drafter(Function<Prompt, ChatResponse> answer) {
        ChatModel model = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                prompts.add(prompt);
                return answer.apply(prompt);
            }
        };
        return new SpringAiMessageDrafter(model, "test", "configured-model",
                new ClassPathResource("prompts/system.st"), new ClassPathResource("prompts/user.st"));
    }

    static String json(Draft d) throws Exception {
        return JSON.writeValueAsString(new LlmDraft(d.customerSubject(), d.customerBody(), d.agentHeadline(),
                d.agentSummary(), d.recommendedActions()));
    }

    static ChatResponse answer(String model, AssistantMessage... outputs) {
        List<Generation> generations = new ArrayList<>();
        for (AssistantMessage m : outputs) {
            generations.add(new Generation(m));
        }
        return new ChatResponse(generations, ChatResponseMetadata.builder().model(model).build());
    }

    @Test
    void thePromptCarriesTheRulesTheFactsTheLanguageAndTheJsonSchema() {
        Prompt prompt = drafter(p -> null).prompt(sheet);

        assertThat(prompt.getInstructions()).hasSize(2);
        assertThat(prompt.getInstructions().get(0).getMessageType()).isEqualTo(MessageType.SYSTEM);
        assertThat(prompt.getInstructions().get(0).getText())
                .contains("only source of truth", "prices, fees, refunds", "UTC");
        assertThat(prompt.getInstructions().get(1).getText())
                .contains("<fact_sheet>", "Hotel Bellavista", TestFacts.HOTEL_REF, "AGENT-ONLY FACTS")
                .contains("Write the customer message in Italian (language tag \"it\")")
                .contains("\"customerSubject\"", "\"recommendedActions\"", "JSON");
    }

    @Test
    void theSystemPromptIsIdenticalForEveryOutcomeSoProvidersCanCacheIt() {
        SpringAiMessageDrafter d = drafter(p -> null);
        String a = d.prompt(sheet).getInstructions().get(0).getText();
        String b = d.prompt(FactSheet.of(TestFacts.outcome(OutcomeStatus.MANUAL_REVIEW, "de"))).getInstructions().get(0).getText();

        assertThat(a).isEqualTo(b);
    }

    @Test
    void parsesTheAnswerAndReportsTheModelThatActuallyAnswered() throws Exception {
        Draft good = TestFacts.goodRebookedDraft();

        Drafted drafted = drafter(p -> answer("claude-opus-5-5", new AssistantMessage(jsonUnchecked(good)))).draft(sheet);

        assertThat(drafted.draft()).isEqualTo(good);
        assertThat(drafted.model()).isEqualTo("test/claude-opus-5-5");
    }

    @Test
    void thinkingBlocksAreSkippedAndOnlyTheAnswerIsParsed() {
        AssistantMessage thinking = AssistantMessage.builder().content("").properties(Map.of("signature", "sig-1")).build();
        AssistantMessage redacted = AssistantMessage.builder().properties(Map.of("data", "opaque")).build();
        AssistantMessage text = new AssistantMessage(jsonUnchecked(TestFacts.goodRebookedDraft()));

        Drafted drafted = drafter(p -> answer("m", thinking, redacted, text)).draft(sheet);

        assertThat(drafted.draft().customerBody()).contains("Hotel Bellavista");
    }

    @Test
    void aMarkdownFenceAroundTheJsonIsTolerated() {
        String fenced = "```json\n" + jsonUnchecked(TestFacts.goodRebookedDraft()) + "\n```";

        assertThat(drafter(p -> answer("m", new AssistantMessage(fenced))).draft(sheet).draft())
                .isEqualTo(TestFacts.goodRebookedDraft());
    }

    @Test
    void proseInsteadOfJsonIsUnparseable() {
        assertThatThrownBy(() -> drafter(p -> answer("m", new AssistantMessage("Dear Giulia, sorry about the delay!")))
                .draft(sheet))
                .isInstanceOf(DraftUnparseableException.class)
                .hasMessageContaining("not the requested JSON");
    }

    @Test
    void anEmptyAnswerSuchAsARefusalIsUnparseable() {
        AssistantMessage thinkingOnly = AssistantMessage.builder().content("").properties(Map.of("signature", "s")).build();

        assertThatThrownBy(() -> drafter(p -> answer("m", thinkingOnly)).draft(sheet))
                .isInstanceOf(DraftUnparseableException.class)
                .hasMessageContaining("empty answer");
    }

    @Test
    void aProviderFailurePropagatesForTheServiceToHandle() {
        assertThatThrownBy(() -> drafter(p -> {
            throw new IllegalStateException("503 from provider");
        }).draft(sheet)).isInstanceOf(IllegalStateException.class);
    }

    private static String jsonUnchecked(Draft d) {
        try {
            return json(d);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
