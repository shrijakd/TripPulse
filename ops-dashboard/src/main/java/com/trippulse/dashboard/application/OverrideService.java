package com.trippulse.dashboard.application;

import com.trippulse.dashboard.application.port.out.DashboardMetrics;
import com.trippulse.dashboard.application.port.out.Downstream;
import com.trippulse.dashboard.application.port.out.Downstream.Reply;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.UUID;

/**
 * Approve, reject and retry, sent to the orchestrator in the caller's name. The orchestrator decides
 * whether each is allowed (state, role); the dashboard only validates the input, forwards, and
 * keeps an audit line of who asked for what and what came back.
 */
public final class OverrideService {

    private static final Logger audit = LoggerFactory.getLogger("trippulse.audit");
    private static final Set<String> ACTIONS = Set.of("approve", "reject", "retry");

    private final Downstream downstream;
    private final DashboardMetrics metrics;

    public OverrideService(Downstream downstream, DashboardMetrics metrics) {
        this.downstream = downstream;
        this.metrics = metrics;
    }

    public Reply act(String sagaId, String action, String jsonBody, String actor, String authorization) {
        if (!ACTIONS.contains(action)) {
            throw new IllegalArgumentException("unknown action " + action);
        }
        UUID id = UUID.fromString(sagaId);   // rejects anything that is not a saga id before it reaches a URL
        Reply reply = downstream.sagaAction(id.toString(), action, jsonBody, authorization);
        audit.info("{} {} saga {} -> {}", actor, action, id, reply.status());
        metrics.override(action, reply.status());
        return reply;
    }

    public Reply detail(String sagaId, String authorization) {
        return downstream.sagaDetail(UUID.fromString(sagaId).toString(), authorization);
    }
}
