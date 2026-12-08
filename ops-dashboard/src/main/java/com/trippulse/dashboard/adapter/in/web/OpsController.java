package com.trippulse.dashboard.adapter.in.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trippulse.dashboard.application.LiveUpdates.OpsSnapshot;
import com.trippulse.dashboard.application.OpsProjection;
import com.trippulse.dashboard.application.OverrideService;
import com.trippulse.dashboard.application.port.out.Downstream;
import com.trippulse.dashboard.application.port.out.Downstream.Reply;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The dashboard's own API: the snapshot that starts a live session, and pass-through calls to the
 * orchestrator and the communication service made with the caller's token (see {@link Downstream}).
 */
@RestController
@RequestMapping("/api/v1/ops")
public class OpsController {

    static final String ID = "[A-Za-z0-9._:-]{1,64}";
    static final String UUID = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";

    /** One body for all three actions; for reject the note is the orchestrator's {@code reason}. */
    public record OverrideRequest(@Size(max = 500) String note) {
    }

    private final OpsProjection projection;
    private final OverrideService overrides;
    private final Downstream downstream;
    private final ObjectMapper json;

    public OpsController(OpsProjection projection, OverrideService overrides, Downstream downstream, ObjectMapper json) {
        this.projection = projection;
        this.overrides = overrides;
        this.downstream = downstream;
        this.json = json;
    }

    @GetMapping("/snapshot")
    public ResponseEntity<OpsSnapshot> snapshot() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(projection.snapshot());
    }

    /** The orchestrator's full saga record (steps, holds, decision), for the detail panel. */
    @GetMapping("/sagas/{sagaId}")
    public ResponseEntity<String> saga(@PathVariable @Pattern(regexp = UUID) String sagaId, @AuthenticationPrincipal Jwt jwt) {
        return relay(overrides.detail(sagaId, bearer(jwt)));
    }

    @PostMapping("/sagas/{sagaId}/{action}")
    public ResponseEntity<String> act(@PathVariable @Pattern(regexp = UUID) String sagaId,
                                      @PathVariable @Pattern(regexp = "approve|reject|retry") String action,
                                      @Valid @RequestBody(required = false) OverrideRequest request,
                                      @AuthenticationPrincipal Jwt jwt) {
        String note = request == null ? null : request.note();
        ObjectNode body = json.createObjectNode();
        if (note != null && !note.isBlank()) {
            body.put("reject".equals(action) ? "reason" : "note", note.strip());
        }
        return relay(overrides.act(sagaId, action, body.toString(), jwt.getSubject(), bearer(jwt)));
    }

    @GetMapping("/bookings/{bookingId}/messages")
    public ResponseEntity<String> messages(@PathVariable @Pattern(regexp = ID) String bookingId,
                                           @AuthenticationPrincipal Jwt jwt) {
        return relay(downstream.messagesOf(bookingId, bearer(jwt)));
    }

    @GetMapping("/messages/{messageId}")
    public ResponseEntity<String> message(@PathVariable @Pattern(regexp = ID) String messageId,
                                          @AuthenticationPrincipal Jwt jwt) {
        return relay(downstream.message(messageId, bearer(jwt)));
    }

    private static String bearer(Jwt jwt) {
        return "Bearer " + jwt.getTokenValue();
    }

    private static final java.util.regex.Pattern CREATED_SAGA = java.util.regex.Pattern.compile(".*/api/v1/sagas/(" + UUID + ")$");

    private static ResponseEntity<String> relay(Reply reply) {
        MediaType type = reply.status() >= 400 ? MediaType.APPLICATION_PROBLEM_JSON : MediaType.APPLICATION_JSON;
        ResponseEntity.BodyBuilder response = ResponseEntity.status(reply.status()).contentType(type)
                .cacheControl(CacheControl.noStore());
        // A retry answers 201 with the orchestrator's URL of the new saga; the browser gets ours.
        if (reply.location() != null) {
            java.util.regex.Matcher saga = CREATED_SAGA.matcher(reply.location());
            if (saga.matches()) {
                response.location(java.net.URI.create("/api/v1/ops/sagas/" + saga.group(1)));
            }
        }
        return response.body(reply.body());
    }
}
