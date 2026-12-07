package com.trippulse.impact.adapter.streams.state;

import com.trippulse.impact.domain.AlertEpisode;
import com.trippulse.impact.domain.DeduplicationPolicy;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static com.trippulse.impact.TestData.BA0548;
import static com.trippulse.impact.TestData.T0;
import static com.trippulse.impact.TestData.delay;
import static com.trippulse.impact.TestData.domain;
import static org.assertj.core.api.Assertions.assertThat;

class StateSerdeTest {

    private final JsonStateSerde<EpisodeState> episodes = new JsonStateSerde<>(EpisodeState.class);
    private final JsonStateSerde<BookingKeysState> keys = new JsonStateSerde<>(BookingKeysState.class);

    @Test
    void episodeSurvivesTheChangelogRoundTrip() {
        DeduplicationPolicy policy = new DeduplicationPolicy(Duration.ofMinutes(30), Duration.ofMinutes(30), Duration.ofMinutes(30));
        AlertEpisode opened = policy.decide(Optional.empty(), domain(delay("d1", BA0548, 45, T0)), T0).episode();
        AlertEpisode escalated = policy.decide(Optional.of(opened), domain(delay("d2", BA0548, 120, T0.plusSeconds(90))),
                T0.plusSeconds(90)).episode();

        byte[] bytes = episodes.serializer().serialize("t", EpisodeState.of(escalated));
        AlertEpisode restored = episodes.deserializer().deserialize("t", bytes).toDomain();

        assertThat(restored).isEqualTo(escalated);
        assertThat(new String(bytes, StandardCharsets.UTF_8)).contains("\"v\":1", "\"windowEnd\":\"2026-12-07T14:00:00Z\"");
    }

    @Test
    void newerFormatsWithExtraFieldsStillRestore() {
        String json = "{\"v\":2,\"version\":7,\"impactKeys\":[\"LOC:FCO\"],\"addedInV2\":true}";

        BookingKeysState state = keys.deserializer().deserialize("t", json.getBytes(StandardCharsets.UTF_8));

        assertThat(state.version()).isEqualTo(7);
        assertThat(state.impactKeys()).containsExactly("LOC:FCO");
    }

    @Test
    void nullsPassThrough() {
        assertThat(keys.serializer().serialize("t", null)).isNull();
        assertThat(keys.deserializer().deserialize("t", null)).isNull();
        assertThat(BookingKeysState.of(1, null).impactKeys()).isEqualTo(List.of());
    }
}
