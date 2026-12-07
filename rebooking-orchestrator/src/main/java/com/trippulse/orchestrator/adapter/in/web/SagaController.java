package com.trippulse.orchestrator.adapter.in.web;

import com.trippulse.orchestrator.adapter.in.web.SagaViews.ApproveRequest;
import com.trippulse.orchestrator.adapter.in.web.SagaViews.CurrentItemView;
import com.trippulse.orchestrator.adapter.in.web.SagaViews.RejectRequest;
import com.trippulse.orchestrator.adapter.in.web.SagaViews.SagaDetail;
import com.trippulse.orchestrator.adapter.in.web.SagaViews.SagaSummary;
import com.trippulse.orchestrator.application.port.in.SagaAdministration;
import com.trippulse.orchestrator.domain.SagaStatus;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Saga API for agents and the ops dashboard. Unsecured until phase 6 (JWT): there approve and
 * reject require the {@code agent} role and the decider comes from the token, not the body.
 */
@RestController
@RequestMapping("/api/v1")
class SagaController {

    private final SagaAdministration sagas;

    SagaController(SagaAdministration sagas) {
        this.sagas = sagas;
    }

    @GetMapping("/sagas")
    List<SagaSummary> list(@RequestParam(required = false) String status,
                           @RequestParam(required = false) String bookingId,
                           @RequestParam(defaultValue = "50") int limit) {
        SagaStatus s = status == null || status.isBlank() ? null : SagaStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        return sagas.list(s, bookingId, limit).stream().map(SagaSummary::of).toList();
    }

    @GetMapping("/sagas/{sagaId}")
    SagaDetail get(@PathVariable UUID sagaId) {
        return sagas.find(sagaId).map(SagaDetail::of).orElseThrow(() -> new SagaAdministration.UnknownSagaException(sagaId));
    }

    @PostMapping("/sagas/{sagaId}/approve")
    SagaDetail approve(@PathVariable UUID sagaId, @Valid @RequestBody ApproveRequest body) {
        return SagaDetail.of(sagas.approve(sagaId, body.decidedBy(), body.note()));
    }

    @PostMapping("/sagas/{sagaId}/reject")
    SagaDetail reject(@PathVariable UUID sagaId, @Valid @RequestBody RejectRequest body) {
        return SagaDetail.of(sagas.reject(sagaId, body.decidedBy(), body.reason()));
    }

    @GetMapping("/bookings/{bookingId}/items")
    List<CurrentItemView> currentItems(@PathVariable String bookingId) {
        return sagas.currentItems(bookingId).stream().map(CurrentItemView::of).toList();
    }
}
