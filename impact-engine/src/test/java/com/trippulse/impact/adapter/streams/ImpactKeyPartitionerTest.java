package com.trippulse.impact.adapter.streams;

import com.trippulse.domain.disruption.DisruptionType;
import org.apache.kafka.clients.producer.internals.BuiltInPartitioner;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImpactKeyPartitionerTest {

    private final ImpactKeyPartitioner partitioner = new ImpactKeyPartitioner();

    /**
     * The whole join rests on this: an index entry must land where the producer's default
     * partitioner put the alert with the same impact key.
     */
    @ParameterizedTest
    @ValueSource(strings = {"LOC:FCO", "LOC:LHR", "FLT:BA0548:2026-12-07", "FLT:AZ0203:2026-12-07",
            "SUP:TOUR-FCO-COLOSSEUM", "SUP:HTL|ODD|ID"})
    void indexEntryLandsOnTheAlertsPartition(String impactKey) {
        int producerPartition = BuiltInPartitioner.partitionForKey(impactKey.getBytes(StandardCharsets.UTF_8), 12);

        for (String bookingId : new String[]{"BK-00001", "BK-00002", "BK-19999"}) {
            assertThat(partitioner.partition("t", StateKeys.indexKey(impactKey, bookingId), null, 12))
                    .isEqualTo(producerPartition);
        }
    }

    @Test
    void compositeKeysSplitBackIntoTheirParts() {
        String key = StateKeys.indexKey("SUP:HTL|ODD", "BK-1");

        assertThat(StateKeys.impactKeyOf(key)).isEqualTo("SUP:HTL|ODD");
        assertThat(StateKeys.suffixOf(key)).isEqualTo("BK-1");
        assertThat(key).startsWith(StateKeys.prefix("SUP:HTL|ODD"));
        assertThat(key).doesNotStartWith(StateKeys.prefix("SUP:HTL"));
        assertThat(StateKeys.episodeKey("LOC:FCO", DisruptionType.AIRPORT_CLOSURE)).startsWith(StateKeys.prefix("LOC:FCO"));
        assertThatThrownBy(() -> StateKeys.impactKeyOf("LOC:FCO")).isInstanceOf(IllegalArgumentException.class);
    }
}
