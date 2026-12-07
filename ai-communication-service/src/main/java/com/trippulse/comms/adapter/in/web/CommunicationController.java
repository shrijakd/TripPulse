package com.trippulse.comms.adapter.in.web;

import com.trippulse.comms.application.port.in.LlmStatusQuery;
import com.trippulse.comms.application.port.in.PreviewCommunicationUseCase;
import com.trippulse.comms.application.port.out.CommunicationRepository;
import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.GenerationMode;
import com.trippulse.comms.domain.OutcomeFacts;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Read side of the message log, plus a preview endpoint for working on prompts and guardrails. */
@RestController
@RequestMapping("/api/v1/communications")
class CommunicationController {

    private static final int MAX_LIMIT = 500;

    private final CommunicationRepository repository;
    private final PreviewCommunicationUseCase preview;
    private final LlmStatusQuery llm;

    CommunicationController(CommunicationRepository repository, PreviewCommunicationUseCase preview, LlmStatusQuery llm) {
        this.repository = repository;
        this.preview = preview;
        this.llm = llm;
    }

    @GetMapping
    List<CommunicationMessage> list(@RequestParam(required = false) String bookingId,
                                    @RequestParam(required = false) GenerationMode mode,
                                    @RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        }
        return repository.find(bookingId, mode, limit);
    }

    @GetMapping("/{messageId}")
    CommunicationMessage get(@PathVariable UUID messageId) {
        return repository.findById(messageId).orElseThrow(() -> new UnknownMessageException(messageId));
    }

    @GetMapping("/stats")
    Map<String, Map<String, Long>> stats() {
        return repository.stats();
    }

    @GetMapping("/llm")
    LlmStatusQuery.LlmStatus llm() {
        return llm.llmStatus();
    }

    /** Writes the message for a posted outcome; nothing is stored or sent. Calls the LLM if one is configured. */
    @PostMapping("/preview")
    PreviewCommunicationUseCase.Preview preview(@RequestBody OutcomeFacts facts) {
        return preview.preview(facts);
    }

    static class UnknownMessageException extends RuntimeException {
        UnknownMessageException(UUID id) {
            super("no message " + id);
        }
    }
}
