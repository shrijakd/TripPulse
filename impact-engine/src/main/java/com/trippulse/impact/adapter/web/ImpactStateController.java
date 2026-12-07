package com.trippulse.impact.adapter.web;

import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.impact.application.port.in.ImpactStateQuery;
import com.trippulse.impact.domain.AlertEpisode;
import org.apache.kafka.streams.errors.InvalidStateStoreException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * Read-only window into the engine's state: which alert episodes are live, and how many bookings
 * are indexed under an impact key. For operators and the demo; the dashboard (phase 6) builds on it.
 */
@RestController
@RequestMapping("/api/v1/impact")
public class ImpactStateController {

    private final ImpactStateQuery query;

    public ImpactStateController(ImpactStateQuery query) {
        this.query = query;
    }

    @GetMapping("/episodes")
    public List<EpisodeView> episodes() {
        return query.episodes().stream().map(EpisodeView::of).toList();
    }

    @GetMapping("/index/{impactKey}")
    public ImpactStateQuery.IndexedBookings index(@PathVariable String impactKey,
                                                  @RequestParam(defaultValue = "20") int limit) {
        String canonical = ImpactKey.parse(impactKey).value();
        return query.bookingsUnder(canonical, Math.clamp(limit, 0, 500));
    }

    @ExceptionHandler(InvalidStateStoreException.class)
    ResponseEntity<ProblemDetail> notQueryable(InvalidStateStoreException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "State is not queryable yet (starting or rebalancing): " + e.getMessage());
        problem.setTitle("Impact state unavailable");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "5").body(problem);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ProblemDetail> badRequest(IllegalArgumentException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
        problem.setTitle("Invalid request");
        return ResponseEntity.badRequest().body(problem);
    }

    public record EpisodeView(
            String episodeId,
            String impactKey,
            String type,
            String alertLevel,
            int revision,
            int alertCount,
            String effectiveEventId,
            Instant windowStart,
            Instant windowEnd,
            long delayMinutes,
            String description,
            Instant openedAt,
            Instant lastSeenAt) {

        static EpisodeView of(AlertEpisode e) {
            var d = e.effective();
            return new EpisodeView(e.episodeId(), d.scope().value(), d.type().name(), d.level().name(), e.revision(),
                    e.alertCount(), d.id().value(), d.window().start(), d.window().end(), d.delay().toMinutes(),
                    d.description(), e.openedAt(), e.lastSeenAt());
        }
    }
}
