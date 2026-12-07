package com.trippulse.comms.adapter.out.kafka;

import com.trippulse.avro.comms.CommunicationGenerated;
import com.trippulse.avro.comms.GenerationMode;
import com.trippulse.comms.TestFacts;
import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.FallbackReason;
import com.trippulse.comms.domain.OutcomeStatus;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AvroCommunicationMapperTest {

    @Test
    void aTemplateMessageSurvivesTheAvroRoundTripWithItsReason() throws Exception {
        CommunicationMessage m = new CommunicationMessage(UUID.randomUUID(), "out-1", "saga-1", TestFacts.BOOKING,
                OutcomeStatus.ROLLED_BACK,
                new CommunicationMessage.CustomerMessage("EMAIL", "fr", "Des nouvelles", "Bonjour Giulia, ..."),
                new CommunicationMessage.AgentSummary("ROLLED_BACK: booking", "Failed at HOLD_TOUR.",
                        List.of("Call the customer."), List.of("TRIP_STILL_AFFECTED")),
                com.trippulse.comms.domain.GenerationMode.FALLBACK_TEMPLATE, FallbackReason.GUARDRAIL_VIOLATION,
                "anthropic/claude-opus-5-5", List.of("MONEY_OR_COMPENSATION customerBody: €"), 2140L, TestFacts.T0);

        ByteBuffer bytes = AvroCommunicationMapper.toAvro(m).toByteBuffer();
        CommunicationGenerated back = CommunicationGenerated.fromByteBuffer(bytes);

        assertThat(back.getMessageId()).isEqualTo(m.messageId().toString());
        assertThat(back.getGenerationMode()).isEqualTo(GenerationMode.FALLBACK_TEMPLATE);
        assertThat(back.getFallbackReason()).isEqualTo("GUARDRAIL_VIOLATION");
        assertThat(back.getGuardrailViolations()).containsExactly("MONEY_OR_COMPENSATION customerBody: €");
        assertThat(back.getAgentSummary().getRiskFlags()).containsExactly("TRIP_STILL_AFFECTED");
        assertThat(back.getCustomerMessage().getLanguage()).isEqualTo("fr");
        assertThat(back.getModel()).isEqualTo("anthropic/claude-opus-5-5");
        assertThat(back.getGeneratedAt()).isEqualTo(TestFacts.T0);
    }
}
