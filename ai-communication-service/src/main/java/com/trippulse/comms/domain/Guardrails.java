package com.trippulse.comms.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks a draft against the fact sheet. Deterministic, language-agnostic where it can be, and
 * cheap: it runs on every message, LLM-written or not.
 *
 * <p>The central rule is "nothing that is not on the sheet": every number, clock time and
 * reference code in the text must appear in the section of the sheet that the text is allowed to
 * use (the customer section for the customer message; both sections for the agent summary). A
 * made-up price, refund amount, delay length or confirmation code fails this rule whatever words
 * surround it. The other rules catch what has no digits: money words, contact details, claims that
 * contradict the outcome, and omissions.
 *
 * <p>Known limit: numbers written as words ("five hours") are not caught by the number rule. The
 * prompt asks for digits, and the money and contradiction rules still apply.
 */
public final class Guardrails {

    static final int MAX_SUBJECT = 120;
    static final int MAX_BODY = 1500;
    static final int MAX_HEADLINE = 160;
    static final int MAX_SUMMARY = 1000;
    static final int MAX_ACTIONS = 5;
    static final int MAX_ACTION = 240;

    private static final Pattern DIGITS = Pattern.compile("\\d+");
    /** 24-hour clock: 14:05, and the French 14h05. A dot is not accepted: 07.12 is usually a date. */
    private static final Pattern CLOCK_24 = Pattern.compile("(?<![\\d:])([01]?\\d|2[0-3])[:h]([0-5]\\d)(?![\\d:])");
    /** 12-hour clock: 2 pm, 2:30pm, 11 a.m. */
    private static final Pattern CLOCK_12 = Pattern.compile(
            "(?<![\\d:])(1[0-2]|0?[1-9])(?::([0-5]\\d))?\\s?([ap])\\.?\\s?m\\b\\.?", Pattern.CASE_INSENSITIVE);
    private static final Pattern MONEY_SYMBOL = Pattern.compile(
            "[€$£¥₹]|\\b(?:USD|EUR|GBP|CHF|JPY|INR|AUD|CAD|SEK|NOK|DKK)\\b");
    /** Word stems for refunds, compensation, vouchers and prices in the five supported languages. */
    private static final Pattern MONEY_WORD = Pattern.compile(
            "\\b(?:refund|reimburs|compensat|voucher|complimentary|price|fee\\b|fees\\b|free of charge|cost"
                    + "|reembols|compensaci|indemniza|precio|gratis"
                    + "|erstatt|entschädig|gutschein|preis|kosten|gebühr"
                    + "|rembours|indemnis|dédommag|bon d'achat|prix|frais|gratuit"
                    + "|rimbors|risarc|indennizz|prezzo|costo|gratuit)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CONTACT = Pattern.compile(
            "https?://|\\bwww\\.|[\\w.+-]+@[\\w-]+\\.[\\w.-]+|\\+\\s?\\d|\\btel\\.?:", Pattern.CASE_INSENSITIVE);

    /** Phrases that claim a change, per language. Applied only when the outcome changed nothing. */
    private static final Map<String, List<String>> CHANGE_CLAIMS = Map.of(
            "en", List.of("have been rebooked", "has been rebooked", "we rebooked", "we have rebooked",
                    "we have moved", "has been moved", "has been replaced", "your new booking", "your new reservation"),
            "es", List.of("hemos cambiado", "ha sido cambiad", "nueva reserva", "hemos reprogramado", "ha sido reprogramad"),
            "de", List.of("umgebucht", "neue buchung", "haben wir verlegt", "wurde verlegt", "wurde ersetzt"),
            "fr", List.of("nouvelle réservation", "avons modifié", "a été remplacé", "a été déplacé", "avons déplacé"),
            "it", List.of("nuova prenotazione", "abbiamo spostato", "è stato sostituit", "è stata sostituit", "è stato spostat"));

    public List<Violation> check(Draft draft, FactSheet sheet) {
        OutcomeFacts facts = sheet.facts();
        List<Violation> v = new ArrayList<>();

        length(v, "customerSubject", draft.customerSubject(), MAX_SUBJECT);
        length(v, "customerBody", draft.customerBody(), MAX_BODY);
        length(v, "agentHeadline", draft.agentHeadline(), MAX_HEADLINE);
        length(v, "agentSummary", draft.agentSummary(), MAX_SUMMARY);
        if (draft.recommendedActions().size() > MAX_ACTIONS) {
            v.add(new Violation(GuardrailRule.LENGTH, "recommendedActions",
                    draft.recommendedActions().size() + " actions, at most " + MAX_ACTIONS));
        }
        for (int i = 0; i < draft.recommendedActions().size(); i++) {
            length(v, "recommendedActions[" + i + "]", draft.recommendedActions().get(i), MAX_ACTION);
        }

        String language = facts.customer().primaryLanguage();
        factsOnly(v, "customerSubject", draft.customerSubject(), sheet.customerScope(), language, facts);
        factsOnly(v, "customerBody", draft.customerBody(), sheet.customerScope(), language, facts);
        factsOnly(v, "agentHeadline", draft.agentHeadline(), sheet.agentScope(), "en", facts);
        factsOnly(v, "agentSummary", draft.agentSummary(), sheet.agentScope(), "en", facts);
        for (int i = 0; i < draft.recommendedActions().size(); i++) {
            factsOnly(v, "recommendedActions[" + i + "]", draft.recommendedActions().get(i), sheet.agentScope(), "en", facts);
        }

        String body = fold(draft.customerBody());
        if (!body.contains(fold(facts.customer().firstName()))) {
            v.add(new Violation(GuardrailRule.MISSING_CUSTOMER_NAME, "customerBody", facts.customer().firstName()));
        }
        for (ItemChange change : facts.newArrangements()) {
            if (!body.contains(fold(change.newName()))) {
                v.add(new Violation(GuardrailRule.MISSING_NEW_ARRANGEMENT, "customerBody", change.newName()));
            }
        }
        return List.copyOf(v);
    }

    private static void factsOnly(List<Violation> v, String field, String text, FactSheet.Scope scope,
                                  String language, OutcomeFacts facts) {
        if (text.isEmpty()) {
            return;
        }
        // Clock times first, then blank them so their digits are not judged again as loose numbers.
        StringBuilder rest = new StringBuilder(text);
        Matcher m24 = CLOCK_24.matcher(text);
        while (m24.find()) {
            String hhmm = String.format(Locale.ROOT, "%02d:%s", Integer.parseInt(m24.group(1)), m24.group(2));
            if (!scope.clockTimes().contains(hhmm)) {
                v.add(new Violation(GuardrailRule.TIME_NOT_IN_FACTS, field, m24.group()));
            }
            blank(rest, m24.start(), m24.end());
        }
        Matcher m12 = CLOCK_12.matcher(rest.toString());
        while (m12.find()) {
            int hour = Integer.parseInt(m12.group(1)) % 12 + (m12.group(3).equalsIgnoreCase("p") ? 12 : 0);
            String minute = m12.group(2) == null ? "00" : m12.group(2);
            String hhmm = String.format(Locale.ROOT, "%02d:%s", hour, minute);
            if (!scope.clockTimes().contains(hhmm)) {
                v.add(new Violation(GuardrailRule.TIME_NOT_IN_FACTS, field, m12.group().strip()));
            }
            blank(rest, m12.start(), m12.end());
        }

        Matcher code = FactSheet.CODE.matcher(rest.toString());
        while (code.find()) {
            if (!scope.codes().contains(code.group())) {
                v.add(new Violation(GuardrailRule.REFERENCE_NOT_IN_FACTS, field, code.group()));
            }
            blank(rest, code.start(), code.end());
        }

        Matcher digits = DIGITS.matcher(rest.toString());
        while (digits.find()) {
            if (!scope.numbers().contains(FactSheet.Scope.normalise(digits.group()))) {
                v.add(new Violation(GuardrailRule.NUMBER_NOT_IN_FACTS, field, digits.group()));
            }
        }

        Matcher money = MONEY_SYMBOL.matcher(text);
        if (money.find()) {
            v.add(new Violation(GuardrailRule.MONEY_OR_COMPENSATION, field, money.group()));
        } else {
            Matcher word = MONEY_WORD.matcher(text);
            if (word.find()) {
                v.add(new Violation(GuardrailRule.MONEY_OR_COMPENSATION, field, word.group()));
            }
        }
        Matcher contact = CONTACT.matcher(text);
        if (contact.find()) {
            v.add(new Violation(GuardrailRule.CONTACT_DETAILS, field, contact.group()));
        }

        if (!facts.status().changedTheTrip()) {
            String folded = fold(text);
            for (String claim : CHANGE_CLAIMS.getOrDefault(language, List.of())) {
                if (folded.contains(fold(claim))) {
                    v.add(new Violation(GuardrailRule.CONTRADICTS_OUTCOME, field, claim));
                    break;
                }
            }
            if (!"en".equals(language)) {
                // Agent fields are English; customer fields may also slip into English.
                for (String claim : CHANGE_CLAIMS.get("en")) {
                    if (folded.contains(claim)) {
                        v.add(new Violation(GuardrailRule.CONTRADICTS_OUTCOME, field, claim));
                        break;
                    }
                }
            }
        }
    }

    private static void length(List<Violation> v, String field, String text, int max) {
        if (text.isEmpty()) {
            v.add(new Violation(GuardrailRule.LENGTH, field, "empty"));
        } else if (text.length() > max) {
            v.add(new Violation(GuardrailRule.LENGTH, field, text.length() + " characters, at most " + max));
        }
    }

    private static void blank(StringBuilder s, int start, int end) {
        for (int i = start; i < end; i++) {
            s.setCharAt(i, ' ');
        }
    }

    /** Case-insensitive form for "does the text mention X"; NFC so composed and decomposed accents compare equal. */
    static String fold(String s) {
        String lower = s.toLowerCase(Locale.ROOT);
        return Normalizer.normalize(lower, Normalizer.Form.NFC);
    }
}
