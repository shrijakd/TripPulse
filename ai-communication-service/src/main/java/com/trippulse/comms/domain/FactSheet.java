package com.trippulse.comms.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The facts of one outcome, rendered as the text the LLM is shown, together with the tokens a
 * message is allowed to contain.
 *
 * <p>Both come from the same rendering on purpose. The guardrails allow exactly the numbers, clock
 * times and reference codes that appear in the text the model saw, so the prompt and the checks
 * can never drift apart: if a fact is added to the sheet, it becomes allowed; if it is not on the
 * sheet, a message that mentions it is rejected.
 *
 * <p>The sheet has two sections. The customer section is what the customer may be told. The agent
 * section adds internal detail (saga id, failed step, the raw failure reason) that may appear in
 * the agent summary but never in the customer message.
 */
public final class FactSheet {

    /** One fixed format, quoted verbatim by the prompt: "2026-12-07 14:00 UTC". */
    public static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);

    private static final Pattern DIGITS = Pattern.compile("\\d+");
    /** Upper-case codes with at least one digit and one dash, e.g. CNF-HTL-1A2B3C or BK-000123. */
    static final Pattern CODE = Pattern.compile(
            "(?<![A-Za-z0-9-])(?=[A-Z0-9-]*\\d)(?=[A-Z0-9-]*[A-Z])[A-Z0-9]+(?:-[A-Z0-9]+)+(?![A-Za-z0-9-])");

    private final OutcomeFacts facts;
    private final String customerSection;
    private final String agentSection;
    private final Scope customerScope;
    private final Scope agentScope;

    private FactSheet(OutcomeFacts facts) {
        this.facts = facts;
        List<Instant> customerInstants = new ArrayList<>();
        this.customerSection = renderCustomerSection(facts, customerInstants);
        List<Instant> agentInstants = new ArrayList<>(customerInstants);
        this.agentSection = renderAgentSection(facts, agentInstants);
        this.customerScope = Scope.of(customerSection, customerInstants);
        this.agentScope = Scope.of(customerSection + "\n" + agentSection, agentInstants);
    }

    public static FactSheet of(OutcomeFacts facts) {
        return new FactSheet(facts);
    }

    public OutcomeFacts facts() {
        return facts;
    }

    /** What the customer may be told. */
    public String customerSection() {
        return customerSection;
    }

    /** Internal detail for the agent summary only. */
    public String agentSection() {
        return agentSection;
    }

    /** The full sheet as the LLM sees it. */
    public String render() {
        return customerSection + "\n\n" + agentSection;
    }

    public Scope customerScope() {
        return customerScope;
    }

    public Scope agentScope() {
        return agentScope;
    }

    public static String time(Instant instant) {
        return TIME_FORMAT.format(instant);
    }

    /** "6 hours", "45 minutes", "1 hour 30 minutes". */
    public static String duration(Duration d) {
        long minutes = Math.max(0, d.toMinutes());
        long h = minutes / 60;
        long m = minutes % 60;
        if (h == 0) {
            return m + (m == 1 ? " minute" : " minutes");
        }
        String hours = h + (h == 1 ? " hour" : " hours");
        return m == 0 ? hours : hours + " " + m + (m == 1 ? " minute" : " minutes");
    }

    /** "FLIGHT_DELAY" becomes "flight delay". */
    public static String humanize(String enumName) {
        return enumName.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static String renderCustomerSection(OutcomeFacts f, List<Instant> instants) {
        StringBuilder s = new StringBuilder();
        s.append("CUSTOMER FACTS (the customer message may use only these)\n");
        s.append("Booking reference: ").append(f.bookingId()).append('\n');
        s.append("Customer name: ").append(f.customer().displayName()).append('\n');
        s.append('\n');
        s.append("Disruption: ").append(humanize(f.disruptionType())).append('\n');
        s.append("Disruption affects: ").append(f.disruptionScopeKey()).append('\n');
        s.append("Severity: ").append(humanize(f.severityBand())).append('\n');
        s.append("Disruption from: ").append(time(f.disruptionWindow().start())).append('\n');
        s.append("Disruption until: ").append(time(f.disruptionWindow().end())).append('\n');
        s.append("Disruption length: ").append(duration(f.disruptionWindow().length())).append('\n');
        instants.add(f.disruptionWindow().start());
        instants.add(f.disruptionWindow().end());
        s.append('\n');
        s.append("Outcome: ").append(f.status()).append('\n');
        s.append("What the outcome means: ").append(meaning(f.status())).append('\n');
        if (!f.changes().isEmpty()) {
            s.append('\n').append("Items of the trip affected by the disruption:\n");
            int n = 1;
            for (ItemChange c : f.changes()) {
                s.append(n++).append(". ").append(humanize(c.itemType())).append(": \"").append(c.originalName()).append("\"\n");
                s.append("   Original time: ").append(time(c.originalWindow().start()))
                        .append(" to ").append(time(c.originalWindow().end())).append('\n');
                instants.add(c.originalWindow().start());
                instants.add(c.originalWindow().end());
                ChangeAction shown = f.status().changedTheTrip() ? c.action() : ChangeAction.UNCHANGED;
                s.append("   What happened: ").append(action(shown)).append('\n');
                if (shown.hasNewArrangement()) {
                    s.append("   New arrangement: \"").append(c.newName()).append("\"\n");
                    s.append("   New time: ").append(time(c.newWindow().start()))
                            .append(" to ").append(time(c.newWindow().end())).append('\n');
                    instants.add(c.newWindow().start());
                    instants.add(c.newWindow().end());
                    if (c.newReference() != null) {
                        s.append("   New confirmation reference: ").append(c.newReference()).append('\n');
                    }
                }
            }
        }
        return s.toString().stripTrailing();
    }

    private static String renderAgentSection(OutcomeFacts f, List<Instant> instants) {
        StringBuilder s = new StringBuilder();
        s.append("AGENT-ONLY FACTS (may appear in the agent summary, never in the customer message)\n");
        s.append("Saga: ").append(f.sagaId()).append('\n');
        if (f.disruptionId() != null) {
            s.append("Disruption id: ").append(f.disruptionId()).append('\n');
        }
        s.append("Decided at: ").append(time(f.decidedAt())).append('\n');
        instants.add(f.decidedAt());
        if (f.failedStep() != null) {
            s.append("Failed step: ").append(f.failedStep()).append('\n');
        }
        String reason = sanitisedFailureReason(f);
        if (reason != null) {
            s.append("Failure reason: ").append(reason).append('\n');
        }
        for (ItemChange c : f.changes()) {
            s.append("Item ").append(c.itemId()).append(" supplier: ").append(c.originalSupplierId());
            if (f.status().changedTheTrip() && c.action().hasNewArrangement() && c.newSupplierId() != null) {
                s.append(" -> ").append(c.newSupplierId());
            }
            s.append('\n');
        }
        return s.toString().stripTrailing();
    }

    private static final Pattern URL = Pattern.compile("\"?https?://\\S+\"?");

    /**
     * The saga's failure reason with internal URLs removed and its length capped. It is written by
     * code (exception messages), not for people, and an internal hostname has no place in a summary.
     */
    public static String sanitisedFailureReason(OutcomeFacts f) {
        if (f.failureReason() == null || f.failureReason().isBlank()) {
            return null;
        }
        String reason = URL.matcher(f.failureReason().strip()).replaceAll("the supplier endpoint")
                .replaceAll("\\s+", " ");
        return reason.length() <= 300 ? reason : reason.substring(0, 297) + "...";
    }

    static String meaning(OutcomeStatus status) {
        return switch (status) {
            case REBOOKED -> "The affected items were rebooked. The new arrangements listed below are confirmed "
                    + "with the suppliers.";
            case ROLLED_BACK -> "Rebooking was attempted but could not be completed, so every change was undone. "
                    + "The original bookings are unchanged and may still be affected by the disruption. "
                    + "A travel agent will follow up.";
            case MANUAL_REVIEW -> "Rebooking could not be completed automatically. A travel agent is now reviewing "
                    + "the booking personally. Nothing new is confirmed yet.";
            case REJECTED -> "A travel agent reviewed the proposed changes and decided to keep the original "
                    + "arrangements. Nothing was changed.";
            case NO_ACTION_NEEDED -> "The booking is not affected and nothing needs to change.";
        };
    }

    private static String action(ChangeAction action) {
        return switch (action) {
            case UNCHANGED -> "unchanged";
            case REPLACED -> "replaced by a new arrangement";
            case RESCHEDULED -> "moved to a new time";
            case CANCELLED -> "cancelled without a replacement";
        };
    }

    /**
     * The tokens a text may contain: numbers (as digit runs, compared without leading zeros),
     * clock times as "HH:mm", and upper-case reference codes.
     */
    public record Scope(Set<String> numbers, Set<String> clockTimes, Set<String> codes) {

        static Scope of(String text, List<Instant> instants) {
            Set<String> codes = new LinkedHashSet<>();
            Matcher c = CODE.matcher(text);
            while (c.find()) {
                codes.add(c.group());
            }
            // Digits inside a code are part of the code, not numbers: the 5 in CNF-TOR-3B8N5V2C6L
            // must not let a message say "5 hours late". The guardrail blanks codes the same way.
            Set<String> numbers = new LinkedHashSet<>();
            Matcher d = DIGITS.matcher(CODE.matcher(text).replaceAll(" "));
            while (d.find()) {
                numbers.add(normalise(d.group()));
            }
            Set<String> times = new LinkedHashSet<>();
            for (Instant i : instants) {
                var t = i.atOffset(ZoneOffset.UTC).toLocalTime();
                times.add(String.format(Locale.ROOT, "%02d:%02d", t.getHour(), t.getMinute()));
            }
            return new Scope(Set.copyOf(numbers), Set.copyOf(times), Set.copyOf(codes));
        }

        /** "007" and "7" are the same number; "0" stays "0". */
        public static String normalise(String digits) {
            String stripped = digits.replaceFirst("^0+(?=\\d)", "");
            return stripped.isEmpty() ? "0" : stripped;
        }
    }
}
