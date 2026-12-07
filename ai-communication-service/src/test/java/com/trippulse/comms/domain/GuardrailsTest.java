package com.trippulse.comms.domain;

import com.trippulse.comms.TestFacts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GuardrailsTest {

    private final Guardrails guardrails = new Guardrails();
    private final FactSheet rebooked = FactSheet.of(TestFacts.outcome(OutcomeStatus.REBOOKED));

    private List<Violation> checkBody(FactSheet sheet, String body) {
        Draft good = TestFacts.goodRebookedDraft();
        return guardrails.check(new Draft(good.customerSubject(), body, good.agentHeadline(), good.agentSummary(),
                good.recommendedActions()), sheet);
    }

    private static List<GuardrailRule> rules(List<Violation> violations) {
        return violations.stream().map(Violation::rule).toList();
    }

    private static String rebookedBodyWith(String extra) {
        return TestFacts.goodRebookedDraft().customerBody() + "\n" + extra;
    }

    @Test
    void aFaithfulDraftPasses() {
        assertThat(guardrails.check(TestFacts.goodRebookedDraft(), rebooked)).isEmpty();
    }

    @Test
    void anInventedPriceIsCaughtByTheCurrencyAndTheNumber() {
        List<Violation> v = checkBody(rebooked, rebookedBodyWith("As an apology we added a €49 voucher."));

        assertThat(rules(v)).contains(GuardrailRule.MONEY_OR_COMPENSATION, GuardrailRule.NUMBER_NOT_IN_FACTS);
        assertThat(v).anySatisfy(x -> assertThat(x.detail()).isEqualTo("49"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "You will receive a full refund.",
            "Le enviaremos un reembolso.",
            "Sie erhalten eine Entschädigung.",
            "Vous recevrez un remboursement.",
            "Riceverà un rimborso.",
            "This change is free of charge.",
            "Breakfast tomorrow is complimentary."})
    void promisesAboutMoneyAreCaughtWithoutAnyDigits(String sentence) {
        assertThat(rules(checkBody(rebooked, rebookedBodyWith(sentence)))).containsExactly(GuardrailRule.MONEY_OR_COMPENSATION);
    }

    @Test
    void anInventedClockTimeIsCaught() {
        List<Violation> v = checkBody(rebooked, rebookedBodyWith("Your coach now leaves at 15:30."));

        assertThat(v).extracting(Violation::rule, Violation::detail)
                .contains(org.assertj.core.groups.Tuple.tuple(GuardrailRule.TIME_NOT_IN_FACTS, "15:30"));
    }

    @Test
    void aTwelveHourTimeIsCheckedAgainstTheSameFacts() {
        assertThat(checkBody(rebooked, rebookedBodyWith("Check-in opens at 2 pm."))).isEmpty(); // 14:00 is on the sheet
        assertThat(rules(checkBody(rebooked, rebookedBodyWith("Check-in opens at 3 pm."))))
                .contains(GuardrailRule.TIME_NOT_IN_FACTS);
    }

    @Test
    void anInventedDurationIsCaught() {
        assertThat(rules(checkBody(rebooked, rebookedBodyWith("Your flight is now 5 hours late."))))
                .containsExactly(GuardrailRule.NUMBER_NOT_IN_FACTS);
    }

    @Test
    void anInventedConfirmationCodeIsCaught() {
        List<Violation> v = checkBody(rebooked, rebookedBodyWith("Your coach confirmation is CNF-COA-9Z9Z9Z9Z9Z."));

        assertThat(v).extracting(Violation::rule).contains(GuardrailRule.REFERENCE_NOT_IN_FACTS);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Manage your booking at https://trippulse.example/manage.",
            "Write to help@trippulse.example with questions.",
            "Call us on +44 20 7946 0000.",
            "Visit www.trippulse.example for details."})
    void contactDetailsAreNeverAllowed(String sentence) {
        assertThat(rules(checkBody(rebooked, rebookedBodyWith(sentence)))).contains(GuardrailRule.CONTACT_DETAILS);
    }

    @Test
    void aFailedSagaMustNotBeDescribedAsARebooking() {
        FactSheet rolledBack = FactSheet.of(TestFacts.outcome(OutcomeStatus.ROLLED_BACK));
        Draft draft = new Draft("Update on your trip BK-20419",
                "Dear Giulia, good news: you have been rebooked and everything is sorted.",
                "BK-20419 rolled back", "Hold failed at HOLD_TOUR.", List.of());

        assertThat(rules(guardrails.check(draft, rolledBack))).containsExactly(GuardrailRule.CONTRADICTS_OUTCOME);
    }

    @Test
    void theContradictionCheckSpeaksTheCustomersLanguage() {
        FactSheet rolledBack = FactSheet.of(TestFacts.outcome(OutcomeStatus.ROLLED_BACK, "de"));
        Draft draft = new Draft("Ihre Reise BK-20419", "Guten Tag Giulia, Sie wurden erfolgreich umgebucht.",
                "BK-20419 rolled back", "Hold failed.", List.of());

        assertThat(rules(guardrails.check(draft, rolledBack))).containsExactly(GuardrailRule.CONTRADICTS_OUTCOME);
    }

    @Test
    void everyNewArrangementMustBeNamedToTheCustomer() {
        String body = TestFacts.goodRebookedDraft().customerBody().replace("Hotel Bellavista", "a new hotel");

        assertThat(checkBody(rebooked, body)).extracting(Violation::rule, Violation::detail)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(GuardrailRule.MISSING_NEW_ARRANGEMENT, "Hotel Bellavista"));
    }

    @Test
    void theCustomerMustBeAddressedByName() {
        String body = TestFacts.goodRebookedDraft().customerBody().replace("Dear Giulia,", "Dear customer,");

        assertThat(rules(checkBody(rebooked, body))).containsExactly(GuardrailRule.MISSING_CUSTOMER_NAME);
    }

    @Test
    void agentOnlyFactsMayBeInTheSummaryButNotInTheCustomerMessage() {
        FactSheet manual = FactSheet.of(TestFacts.outcome(OutcomeStatus.MANUAL_REVIEW));
        Draft draft = new Draft("We are reviewing your trip BK-20419",
                "Dear Giulia, a travel agent is reviewing your booking (the tour supplier answered 503).",
                "BK-20419 needs manual review",
                "The tour hold returned 503 at HOLD_TOUR; check every original reservation.",
                List.of("Check each supplier."));

        List<Violation> v = guardrails.check(draft, manual);

        assertThat(v).extracting(Violation::rule, Violation::field)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(GuardrailRule.NUMBER_NOT_IN_FACTS, "customerBody"));
    }

    @Test
    void emptyAndOverlongFieldsAreRejected() {
        Draft draft = new Draft("", "Dear Giulia, " + "x".repeat(Guardrails.MAX_BODY),
                "headline", "summary", List.of("a", "b", "c", "d", "e", "f"));

        assertThat(guardrails.check(draft, FactSheet.of(TestFacts.outcome(OutcomeStatus.REJECTED))))
                .extracting(Violation::rule, Violation::field)
                .contains(org.assertj.core.groups.Tuple.tuple(GuardrailRule.LENGTH, "customerSubject"),
                        org.assertj.core.groups.Tuple.tuple(GuardrailRule.LENGTH, "customerBody"),
                        org.assertj.core.groups.Tuple.tuple(GuardrailRule.LENGTH, "recommendedActions"));
    }

    @Test
    void violationsReadAsRuleFieldAndDetail() {
        assertThat(new Violation(GuardrailRule.NUMBER_NOT_IN_FACTS, "customerBody", "49"))
                .hasToString("NUMBER_NOT_IN_FACTS customerBody: 49");
    }
}
