package com.trippulse.impact.config;

import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartitionInfo;
import org.apache.kafka.streams.KafkaStreams;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.actuate.health.Status;
import org.springframework.kafka.config.StreamsBuilderFactoryBean;
import org.springframework.kafka.core.KafkaAdmin;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KafkaStreamsHealthIndicatorTest {

    @ParameterizedTest
    @CsvSource({"RUNNING,UP", "REBALANCING,UP", "CREATED,OUT_OF_SERVICE", "ERROR,DOWN",
            "PENDING_SHUTDOWN,DOWN", "NOT_RUNNING,DOWN", "PENDING_ERROR,DOWN"})
    void mapsStreamsStateToHealth(KafkaStreams.State state, String expected) {
        KafkaStreams streams = mock(KafkaStreams.class);
        when(streams.state()).thenReturn(state);
        StreamsBuilderFactoryBean factory = mock(StreamsBuilderFactoryBean.class);
        when(factory.getKafkaStreams()).thenReturn(streams);

        var health = new KafkaStreamsHealthIndicator(factory).health();

        assertThat(health.getStatus()).isEqualTo(new Status(expected));
        assertThat(health.getDetails()).containsEntry("state", state.name());
    }

    @Test
    void notStartedIsOutOfService() {
        StreamsBuilderFactoryBean factory = mock(StreamsBuilderFactoryBean.class);

        assertThat(new KafkaStreamsHealthIndicator(factory).health().getStatus()).isEqualTo(Status.OUT_OF_SERVICE);
    }

    @Test
    void startupFailsWhenInputTopicsAreNotCoPartitioned() {
        KafkaAdmin admin = mock(KafkaAdmin.class);
        when(admin.describeTopics(any(String[].class))).thenReturn(Map.of(
                "disruptions.raw", topic("disruptions.raw", 12),
                "bookings.itinerary", topic("bookings.itinerary", 6)));

        assertThatThrownBy(() -> ImpactEngineConfig.verifyCoPartitioning(admin, 12))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bookings.itinerary has 6 partitions");
    }

    @Test
    void startupContinuesWhenCoPartitioned() {
        KafkaAdmin admin = mock(KafkaAdmin.class);
        when(admin.describeTopics(any(String[].class))).thenReturn(Map.of(
                "disruptions.raw", topic("disruptions.raw", 12),
                "bookings.itinerary", topic("bookings.itinerary", 12)));

        assertThatCode(() -> ImpactEngineConfig.verifyCoPartitioning(admin, 12)).doesNotThrowAnyException();
    }

    private static TopicDescription topic(String name, int partitions) {
        Node node = new Node(1, "kafka", 9092);
        List<TopicPartitionInfo> infos = IntStream.range(0, partitions)
                .mapToObj(p -> new TopicPartitionInfo(p, node, List.of(node), List.of(node))).toList();
        return new TopicDescription(name, false, infos);
    }
}
