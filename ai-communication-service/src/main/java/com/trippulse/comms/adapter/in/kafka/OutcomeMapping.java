package com.trippulse.comms.adapter.in.kafka;

import com.trippulse.avro.common.TimeWindow;
import com.trippulse.avro.saga.RebookingOutcome;
import com.trippulse.comms.domain.ChangeAction;
import com.trippulse.comms.domain.Customer;
import com.trippulse.comms.domain.ItemChange;
import com.trippulse.comms.domain.OutcomeFacts;
import com.trippulse.comms.domain.OutcomeStatus;
import com.trippulse.comms.domain.Window;

/** Avro to domain. Anything malformed throws IllegalArgumentException, which goes straight to the DLT. */
public final class OutcomeMapping {

    private OutcomeMapping() {
    }

    public static OutcomeFacts toFacts(RebookingOutcome o) {
        return new OutcomeFacts(
                o.getOutcomeId(),
                o.getSagaId(),
                o.getBookingId(),
                o.getImpactId(),
                o.getDisruptionId(),
                o.getDisruptionType().name(),
                o.getDisruptionScopeKey(),
                window(o.getDisruptionWindow()),
                o.getSeverityBand().name(),
                OutcomeStatus.valueOf(o.getStatus().name()),
                new Customer(o.getCustomer().getCustomerId(), o.getCustomer().getDisplayName(),
                        o.getCustomer().getPreferredLanguage()),
                o.getChanges().stream().map(c -> new ItemChange(
                        c.getItemId(),
                        c.getItemType().name(),
                        ChangeAction.valueOf(c.getAction().name()),
                        c.getOriginalSupplierId(),
                        c.getOriginalName(),
                        window(c.getOriginalWindow()),
                        c.getNewSupplierId(),
                        c.getNewName(),
                        c.getNewWindow() == null ? null : window(c.getNewWindow()),
                        c.getNewSupplierReference())).toList(),
                o.getFailedStep() == null ? null : o.getFailedStep().name(),
                o.getFailureReason(),
                o.getDisruptionIngestedAt(),
                o.getDecidedAt());
    }

    private static Window window(TimeWindow w) {
        return new Window(w.getStart(), w.getEnd());
    }
}
