package com.trippulse.orchestrator.adapter.in.web;

import com.trippulse.orchestrator.application.port.in.SagaAdministration.RetryNotPermittedException;
import com.trippulse.orchestrator.application.port.in.SagaAdministration.UnknownSagaException;
import com.trippulse.orchestrator.application.port.out.ConcurrentSagaUpdateException;
import com.trippulse.orchestrator.domain.IllegalSagaTransitionException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** RFC 9457 problem details. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(UnknownSagaException.class)
    ResponseEntity<ProblemDetail> notFound(UnknownSagaException e) {
        return problem(HttpStatus.NOT_FOUND, "Unknown saga", e.getMessage());
    }

    /** Retrying a saga that ended in manual review, without the admin role. */
    @ExceptionHandler(RetryNotPermittedException.class)
    ResponseEntity<ProblemDetail> forbidden(RetryNotPermittedException e) {
        return problem(HttpStatus.FORBIDDEN, "Retry needs a reviewer", e.getMessage());
    }

    /** Approving a saga that is not waiting for approval, two agents deciding at once, a second retry. */
    @ExceptionHandler({IllegalSagaTransitionException.class, ConcurrentSagaUpdateException.class})
    ResponseEntity<ProblemDetail> conflict(RuntimeException e) {
        return problem(HttpStatus.CONFLICT, "Saga state conflict", e.getMessage());
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> badRequest(Exception e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage());
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String title, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
        p.setTitle(title);
        return ResponseEntity.status(status).body(p);
    }
}
