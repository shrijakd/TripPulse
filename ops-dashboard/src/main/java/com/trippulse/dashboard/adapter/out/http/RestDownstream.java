package com.trippulse.dashboard.adapter.out.http;

import com.trippulse.dashboard.application.port.out.Downstream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * HTTP calls to the orchestrator and the communication service, with the caller's own bearer
 * token. Any status the service returns is passed back unchanged (it already speaks RFC 7807); only
 * a failure to reach it at all becomes a 502.
 */
public final class RestDownstream implements Downstream {

    private static final Logger log = LoggerFactory.getLogger(RestDownstream.class);

    private final RestClient orchestrator;
    private final RestClient comms;

    public RestDownstream(RestClient.Builder builder, URI orchestratorUrl, URI commsUrl, Duration timeout) {
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(timeout);
        requests.setReadTimeout(timeout);
        RestClient.Builder base = builder.clone()
                .requestFactory(requests)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE)
                // Never throw on 4xx/5xx: the status is the answer, and it goes back to the browser.
                .defaultStatusHandler(status -> true, (request, response) -> { });
        this.orchestrator = base.clone().baseUrl(orchestratorUrl.toString()).build();
        this.comms = base.clone().baseUrl(commsUrl.toString()).build();
    }

    @Override
    public Reply sagaDetail(String sagaId, String authorization) {
        return get(orchestrator, "orchestrator", authorization, "/api/v1/sagas/{id}", sagaId);
    }

    @Override
    public Reply sagaAction(String sagaId, String action, String jsonBody, String authorization) {
        try {
            return orchestrator.post()
                    .uri("/api/v1/sagas/{id}/{action}", sagaId, action)
                    .header(HttpHeaders.AUTHORIZATION, authorization)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(jsonBody == null || jsonBody.isBlank() ? "{}" : jsonBody)
                    .exchange((request, response) -> new Reply(response.getStatusCode().value(), body(response.getBody()),
                            response.getHeaders().getFirst(HttpHeaders.LOCATION)));
        } catch (ResourceAccessException e) {
            return unavailable("orchestrator", e);
        }
    }

    @Override
    public Reply messagesOf(String bookingId, String authorization) {
        return get(comms, "communication service", authorization, "/api/v1/communications?bookingId={id}&limit=20", bookingId);
    }

    @Override
    public Reply message(String messageId, String authorization) {
        return get(comms, "communication service", authorization, "/api/v1/communications/{id}", messageId);
    }

    private static Reply get(RestClient client, String service, String authorization, String uri, Object... vars) {
        try {
            return client.get()
                    .uri(uri, vars)
                    .header(HttpHeaders.AUTHORIZATION, authorization)
                    .exchange((request, response) -> new Reply(response.getStatusCode().value(), body(response.getBody())));
        } catch (ResourceAccessException e) {
            return unavailable(service, e);
        }
    }

    private static String body(java.io.InputStream in) throws java.io.IOException {
        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }

    private static Reply unavailable(String service, ResourceAccessException e) {
        log.warn("{} unreachable: {}", service, e.getMessage());
        return Reply.unavailable(service, "not reachable");
    }
}
