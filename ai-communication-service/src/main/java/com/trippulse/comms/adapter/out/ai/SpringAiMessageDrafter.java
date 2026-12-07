package com.trippulse.comms.adapter.out.ai;

import com.trippulse.comms.application.port.out.DraftUnparseableException;
import com.trippulse.comms.application.port.out.MessageDrafter;
import com.trippulse.comms.domain.FactSheet;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.core.io.Resource;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Drafts messages through Spring AI's {@link ChatModel}, so the same code runs against Anthropic,
 * OpenAI (or any OpenAI-compatible server) and Ollama.
 *
 * <ul>
 *   <li><b>Prompt templates</b> live in {@code resources/prompts}. The system prompt has no
 *       variables, so it is byte-identical on every call (and cacheable by providers that cache
 *       prompt prefixes); everything that varies is in the user prompt.</li>
 *   <li><b>Structured output</b>: a {@link BeanOutputConverter} puts the JSON Schema of
 *       {@link LlmDraft} into the prompt and parses the answer. Anything that does not parse is a
 *       {@link DraftUnparseableException}, and the service falls back to the template.</li>
 *   <li><b>Thinking blocks</b>: models that think (Claude Opus 5.5 always does) come back from
 *       Spring AI as extra generations before the answer. Only answer text is read.</li>
 * </ul>
 */
public class SpringAiMessageDrafter implements MessageDrafter {

    private final ChatModel chatModel;
    private final String provider;
    private final String configuredModel;
    private final String systemPrompt;
    private final PromptTemplate userTemplate;
    private final BeanOutputConverter<LlmDraft> converter = new BeanOutputConverter<>(LlmDraft.class);

    public SpringAiMessageDrafter(ChatModel chatModel, String provider, String configuredModel,
                                  Resource systemPrompt, Resource userPrompt) {
        this.chatModel = Objects.requireNonNull(chatModel, "chatModel");
        this.provider = provider;
        this.configuredModel = configuredModel;
        this.systemPrompt = PromptTemplate.builder().resource(systemPrompt).build().render();
        this.userTemplate = PromptTemplate.builder().resource(userPrompt).build();
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public String describe() {
        return provider + "/" + configuredModel;
    }

    /** The exact prompt sent for a sheet. Visible for tests and for the preview endpoint. */
    public Prompt prompt(FactSheet sheet) {
        String tag = sheet.facts().customer().language();
        String languageName = Locale.forLanguageTag(tag).getDisplayLanguage(Locale.ENGLISH);
        String user = userTemplate.render(Map.of(
                "facts", sheet.render(),
                "language", tag,
                "languageName", languageName.isBlank() ? tag : languageName,
                "format", converter.getFormat()));
        return new Prompt(List.of(new SystemMessage(systemPrompt), new UserMessage(user)));
    }

    @Override
    public Drafted draft(FactSheet sheet) {
        ChatResponse response = chatModel.call(prompt(sheet));
        String model = reportedModel(response);
        String answer = answerText(response);
        if (answer.isBlank()) {
            throw new DraftUnparseableException("empty answer (finish reason " + finishReason(response) + ")", model, null);
        }
        LlmDraft parsed;
        try {
            parsed = converter.convert(stripCodeFence(answer));
        } catch (RuntimeException e) {
            throw new DraftUnparseableException("answer is not the requested JSON: " + abbreviate(answer), model, e);
        }
        if (parsed == null) {
            throw new DraftUnparseableException("answer parsed to null", model, null);
        }
        return new Drafted(parsed.toDraft(), model);
    }

    /** The provider's own name for the model that answered, qualified with the provider. */
    private String reportedModel(ChatResponse response) {
        String reported = response == null || response.getMetadata() == null ? null : response.getMetadata().getModel();
        return provider + "/" + (reported == null || reported.isBlank() ? configuredModel : reported);
    }

    /**
     * Text of the answer generations, skipping thinking ("signature" property) and redacted
     * thinking ("data" property) generations, which the Anthropic adapter returns separately.
     */
    static String answerText(ChatResponse response) {
        if (response == null || response.getResults() == null) {
            return "";
        }
        return response.getResults().stream()
                .map(Generation::getOutput)
                .filter(Objects::nonNull)
                .filter(m -> !isThinking(m))
                .map(AssistantMessage::getText)
                .filter(t -> t != null && !t.isBlank())
                .collect(Collectors.joining("\n"))
                .strip();
    }

    private static boolean isThinking(AssistantMessage message) {
        Map<String, Object> properties = message.getMetadata();
        return properties != null && (properties.containsKey("signature") || properties.containsKey("data"));
    }

    private static String finishReason(ChatResponse response) {
        if (response == null || response.getResults() == null || response.getResults().isEmpty()) {
            return "none";
        }
        var metadata = response.getResults().getLast().getMetadata();
        return metadata == null ? "unknown" : String.valueOf(metadata.getFinishReason());
    }

    /** Some models wrap JSON in a markdown fence even when told not to. */
    static String stripCodeFence(String text) {
        String t = text.strip();
        if (t.startsWith("```")) {
            int firstNewline = t.indexOf('\n');
            int lastFence = t.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                return t.substring(firstNewline + 1, lastFence).strip();
            }
        }
        return t;
    }

    private static String abbreviate(String s) {
        String oneLine = s.replaceAll("\\s+", " ");
        return oneLine.length() <= 200 ? oneLine : oneLine.substring(0, 200) + "...";
    }
}
