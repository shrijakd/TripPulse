package com.trippulse.supplier.adapter.in.web;

import com.trippulse.supplier.domain.SupplierRejectedException;
import com.trippulse.supplier.domain.SupplierUnavailableException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.Locale;

/**
 * RFC 9457 problem details. Every problem carries a machine-readable {@code reason} so the
 * orchestrator never has to parse a message.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(SupplierRejectedException.class)
    ResponseEntity<ProblemDetail> rejected(SupplierRejectedException e) {
        HttpStatus status = switch (e.kind()) {
            case OFFER_UNAVAILABLE, HOLD_NOT_ACTIVE -> HttpStatus.CONFLICT;
            case UNKNOWN_HOLD -> HttpStatus.NOT_FOUND;
            case IDEMPOTENCY_CONFLICT -> HttpStatus.UNPROCESSABLE_ENTITY;
        };
        return ResponseEntity.status(status).body(problem(status, "Supplier rejected the request", e.getMessage(), e.kind().name()));
    }

    @ExceptionHandler(SupplierUnavailableException.class)
    ResponseEntity<ProblemDetail> unavailable(SupplierUnavailableException e) {
        long seconds = Math.max(1, (e.retryAfter().toMillis() + 999) / 1000);
        ProblemDetail body = problem(HttpStatus.SERVICE_UNAVAILABLE, "Supplier unavailable", e.getMessage(), e.reason().name());
        body.setProperty("supplierType", e.type().name().toLowerCase(Locale.ROOT));
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
                .body(body);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ProblemDetail> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage(), "INVALID_REQUEST"));
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail, String reason) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setProperty("reason", reason);
        return problem;
    }
}
