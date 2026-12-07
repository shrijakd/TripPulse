package com.trippulse.comms.adapter.out.kafka;

import com.trippulse.avro.comms.AgentSummary;
import com.trippulse.avro.comms.Channel;
import com.trippulse.avro.comms.CommunicationGenerated;
import com.trippulse.avro.comms.CustomerMessage;
import com.trippulse.avro.comms.GenerationMode;
import com.trippulse.avro.common.RebookingOutcomeStatus;
import com.trippulse.comms.domain.CommunicationMessage;

/** Domain to Avro (comms.generated). */
public final class AvroCommunicationMapper {

    private AvroCommunicationMapper() {
    }

    public static CommunicationGenerated toAvro(CommunicationMessage m) {
        return CommunicationGenerated.newBuilder()
                .setMessageId(m.messageId().toString())
                .setOutcomeId(m.outcomeId())
                .setSagaId(m.sagaId())
                .setBookingId(m.bookingId())
                .setOutcomeStatus(RebookingOutcomeStatus.valueOf(m.outcomeStatus().name()))
                .setCustomerMessage(CustomerMessage.newBuilder()
                        .setChannel(Channel.valueOf(m.customerMessage().channel()))
                        .setLanguage(m.customerMessage().language())
                        .setSubject(m.customerMessage().subject())
                        .setBody(m.customerMessage().body())
                        .build())
                .setAgentSummary(AgentSummary.newBuilder()
                        .setHeadline(m.agentSummary().headline())
                        .setSummary(m.agentSummary().summary())
                        .setRecommendedActions(m.agentSummary().recommendedActions())
                        .setRiskFlags(m.agentSummary().riskFlags())
                        .build())
                .setGenerationMode(GenerationMode.valueOf(m.generationMode().name()))
                .setModel(m.model())
                .setFallbackReason(m.fallbackReason() == null ? null : m.fallbackReason().name())
                .setGuardrailViolations(m.guardrailViolations())
                .setGeneratedAt(m.generatedAt())
                .build();
    }
}
