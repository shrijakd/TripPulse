package com.trippulse.comms.adapter.in.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trippulse.comms.TestFacts;
import com.trippulse.comms.application.port.in.LlmStatusQuery;
import com.trippulse.comms.application.port.in.PreviewCommunicationUseCase;
import com.trippulse.comms.application.port.out.CommunicationRepository;
import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.GenerationMode;
import com.trippulse.comms.domain.MessageIds;
import com.trippulse.comms.domain.OutcomeStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(CommunicationController.class)
@org.springframework.context.annotation.Import({com.trippulse.comms.config.SecurityConfig.class, com.trippulse.security.test.TestJwts.MockMvcAsAgent.class})
class CommunicationControllerTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @MockitoBean
    CommunicationRepository repository;

    @MockitoBean
    PreviewCommunicationUseCase preview;

    @MockitoBean
    LlmStatusQuery llm;

    static CommunicationMessage message() {
        return new CommunicationMessage(MessageIds.forOutcome("out-1"), "out-1", "saga-1", TestFacts.BOOKING,
                OutcomeStatus.REBOOKED,
                new CommunicationMessage.CustomerMessage("EMAIL", "en", "Your trip", "Dear Giulia, ..."),
                new CommunicationMessage.AgentSummary("Rebooked", "Hotel replaced.", List.of(), List.of()),
                GenerationMode.LLM, null, "anthropic/claude-opus-5-5", List.of(), 1800L, TestFacts.T0);
    }

    @Test
    void listsMessagesForABooking() throws Exception {
        given(repository.find(TestFacts.BOOKING, GenerationMode.LLM, 10)).willReturn(List.of(message()));

        mvc.perform(get("/api/v1/communications").param("bookingId", TestFacts.BOOKING).param("mode", "LLM").param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].customerMessage.subject").value("Your trip"))
                .andExpect(jsonPath("$[0].generationMode").value("LLM"))
                .andExpect(jsonPath("$[0].model").value("anthropic/claude-opus-5-5"));
    }

    @Test
    void anOutOfRangeLimitIsABadRequest() throws Exception {
        mvc.perform(get("/api/v1/communications").param("limit", "5000"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid request"));
    }

    @Test
    void anUnknownMessageIsNotFound() throws Exception {
        UUID id = UUID.randomUUID();
        given(repository.findById(id)).willReturn(Optional.empty());

        mvc.perform(get("/api/v1/communications/{id}", id)).andExpect(status().isNotFound());
    }

    @Test
    void reportsTheLlmAndItsBreaker() throws Exception {
        given(llm.llmStatus()).willReturn(new LlmStatusQuery.LlmStatus("anthropic/claude-opus-5-5", true, "OPEN", 60f, 30000));

        mvc.perform(get("/api/v1/communications/llm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.breakerState").value("OPEN"))
                .andExpect(jsonPath("$.provider").value("anthropic/claude-opus-5-5"));
    }

    @Test
    void previewsAPostedOutcome() throws Exception {
        given(preview.preview(any())).willReturn(new PreviewCommunicationUseCase.Preview("CUSTOMER FACTS ...", message()));

        mvc.perform(post("/api/v1/communications/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(TestFacts.outcome(OutcomeStatus.REBOOKED))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.factSheet").value("CUSTOMER FACTS ..."))
                .andExpect(jsonPath("$.message.generationMode").value("LLM"));
    }

    @org.junit.jupiter.api.Test
    void needsAnAgentToken() throws Exception {
        mvc.perform(get("/api/v1/communications").header(org.springframework.http.HttpHeaders.AUTHORIZATION, ""))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/communications/stats").header(org.springframework.http.HttpHeaders.AUTHORIZATION,
                        com.trippulse.security.test.TestJwts.noRoles()))
                .andExpect(status().isForbidden());
    }
}
