package com.trippulse.comms.domain;

import com.trippulse.comms.TestFacts;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class FallbackTemplatesTest {

    static Stream<Arguments> everyStatusInEveryLanguage() {
        return Arrays.stream(OutcomeStatus.values()).flatMap(s ->
                Stream.of("en", "es", "de", "fr", "it", "pt-BR").map(lang -> Arguments.of(s, lang)));
    }

    /** The safety net must itself be safe: a template that broke a guardrail would be a bug we ship. */
    @ParameterizedTest(name = "{0} in {1}")
    @MethodSource("everyStatusInEveryLanguage")
    void everyTemplatePassesEveryGuardrail(OutcomeStatus status, String language) {
        FactSheet sheet = FactSheet.of(TestFacts.outcome(status, language));

        Draft draft = FallbackTemplates.render(sheet);

        assertThat(new Guardrails().check(draft, sheet)).isEmpty();
    }

    @Test
    void aRebookingListsEveryNewArrangementWithItsTimeAndReference() {
        Draft draft = FallbackTemplates.render(FactSheet.of(TestFacts.outcome(OutcomeStatus.REBOOKED, "it")));

        assertThat(draft.customerSubject()).isEqualTo("Il suo viaggio BK-20419 è stato aggiornato");
        assertThat(draft.customerBody())
                .startsWith("Gentile Giulia,")
                .contains("- Hotel: Hotel Bellavista, dal 2026-12-07 14:00 UTC al 2026-12-08 08:00 UTC (conferma "
                        + TestFacts.HOTEL_REF + ")")
                .contains("- Escursione: Vatican Museums, dal 2026-12-08 12:00 UTC al 2026-12-08 14:00 UTC (conferma "
                        + TestFacts.TOUR_REF + ")")
                .doesNotContain("Airport transfer");
    }

    @Test
    void anUnsupportedLanguageGetsEnglish() {
        OutcomeFacts facts = TestFacts.outcome(OutcomeStatus.MANUAL_REVIEW, "pt-BR");

        assertThat(FallbackTemplates.languageFor(facts.customer())).isEqualTo("en");
        assertThat(FallbackTemplates.render(FactSheet.of(facts)).customerBody()).startsWith("Dear Giulia,");
    }

    @Test
    void theAgentSummaryCarriesTheFailureForAFailedSaga() {
        Draft draft = FallbackTemplates.render(FactSheet.of(TestFacts.outcome(OutcomeStatus.MANUAL_REVIEW, "fr")));

        assertThat(draft.agentHeadline()).isEqualTo("MANUAL_REVIEW: booking BK-20419, flight delay (high severity)");
        assertThat(draft.agentSummary()).contains("failed at HOLD_TOUR", "returned 503 from the supplier endpoint");
        assertThat(draft.recommendedActions()).hasSize(3).first().asString().contains("original reservation");
    }

    @Test
    void aFailedSagaNeverMentionsTheAlternativesThatWereNotBooked() {
        for (OutcomeStatus status : List.of(OutcomeStatus.ROLLED_BACK, OutcomeStatus.MANUAL_REVIEW, OutcomeStatus.REJECTED)) {
            Draft draft = FallbackTemplates.render(FactSheet.of(TestFacts.outcome(status)));
            assertThat(draft.customerBody()).doesNotContain("Hotel Bellavista", TestFacts.HOTEL_REF);
        }
    }
}
