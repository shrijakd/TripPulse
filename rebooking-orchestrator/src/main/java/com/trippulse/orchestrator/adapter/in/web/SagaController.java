package com.trippulse.orchestrator.adapter.in.web;

import com.trippulse.orchestrator.adapter.in.web.SagaViews.ApproveRequest;
import com.trippulse.orchestrator.adapter.in.web.SagaViews.CurrentItemView;
import com.trippulse.orchestrator.adapter.in.web.SagaViews.RejectRequest;
import com.trippulse.orchestrator.adapter.in.web.SagaViews.RetryRequest;
import com.trippulse.orchestrator.adapter.in.web.SagaViews.SagaDetail;
import com.trippulse.orchestrator.adapter.in.web.SagaViews.SagaSummary;
import com.trippulse.orchestrator.application.port.in.SagaAdministration;
import com.trippulse.orchestrator.application.port.in.SagaAdministration.Requester;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaStatus;
import com.trippulse.security.Roles;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Saga API for agents and the ops dashboard. Every endpoint needs the agent role (see
 * SecurityConfig). Who approved, rejected or retried comes from the access token's subject, never
 * from the request body, so the audit trail cannot be written in someone else's name.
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
    SagaDetail approve(@PathVariable UUID sagaId, @Valid @RequestBody(required = false) ApproveRequest body,
                       @AuthenticationPrincipal Jwt caller) {
        return SagaDetail.of(sagas.approve(sagaId, caller.getSubject(), body == null ? null : body.note()));
    }

    @PostMapping("/sagas/{sagaId}/reject")
    SagaDetail reject(@PathVariable UUID sagaId, @Valid @RequestBody(required = false) RejectRequest body,
                      @AuthenticationPrincipal Jwt caller) {
        return SagaDetail.of(sagas.reject(sagaId, caller.getSubject(), body == null ? null : body.reason()));
    }

    /** Starts a new saga for the same impact. 201 with the new saga; 409 if it cannot or already was. */
    @PostMapping("/sagas/{sagaId}/retry")
    ResponseEntity<SagaDetail> retry(@PathVariable UUID sagaId, @Valid @RequestBody(required = false) RetryRequest body,
                                     JwtAuthenticationToken caller) {
        boolean reviewer = caller.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_" + Roles.ADMIN));
        Saga next = sagas.retry(sagaId, new Requester(caller.getToken().getSubject(), reviewer),
                body == null ? null : body.note());
        return ResponseEntity.created(URI.create("/api/v1/sagas/" + next.id())).body(SagaDetail.of(next));
    }

    @GetMapping("/bookings/{bookingId}/items")
    List<CurrentItemView> currentItems(@PathVariable String bookingId) {
        return sagas.currentItems(bookingId).stream().map(CurrentItemView::of).toList();
    }
}
