package com.trippulse.dashboard.application.port.out;

/**
 * The services behind the dashboard, called on behalf of the signed-in person: their own access
 * token goes along, so each service checks it again and records who acted (the dashboard holds no
 * service account that could do more than the person in front of it).
 *
 * <p>Answers are passed back as they came (status and JSON body), so the browser sees the
 * orchestrator's own 403 / 404 / 409 problem details.
 */
public interface Downstream {

    Reply sagaDetail(String sagaId, String authorization);

    /** @param action approve, reject or retry */
    Reply sagaAction(String sagaId, String action, String jsonBody, String authorization);

    Reply messagesOf(String bookingId, String authorization);

    Reply message(String messageId, String authorization);

    /** @param location the {@code Location} header, when the service created something (a retry) */
    record Reply(int status, String body, String location) {

        public Reply(int status, String body) {
            this(status, body, null);
        }

        public static Reply unavailable(String service, String why) {
            String detail = (service + " is unavailable: " + why).replace("\"", "'");
            return new Reply(502, "{\"type\":\"about:blank\",\"title\":\"Bad Gateway\",\"status\":502,\"detail\":\""
                    + detail + "\"}");
        }
    }
}
