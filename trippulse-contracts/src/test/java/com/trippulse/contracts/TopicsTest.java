package com.trippulse.contracts;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class TopicsTest {

    /** The file Docker Compose uses to create topics locally. */
    private static final Path TOPICS_CONF = Path.of("..", "infra", "kafka", "topics.conf");

    private static List<String[]> topicLines() throws IOException {
        return Files.readAllLines(TOPICS_CONF).stream()
                .map(String::strip)
                .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                .map(l -> l.split("\\s+"))
                .toList();
    }

    @Test
    void localTopicDefinitionsMatchTheJavaConstants() throws IOException {
        Set<String> declared = topicLines().stream().map(cols -> cols[0]).collect(Collectors.toSet());

        assertThat(declared).containsExactlyInAnyOrderElementsOf(Topics.ALL);
    }

    @Test
    void everyTopicLineHasNamePartitionsPolicyAndRetention() throws IOException {
        assertThat(topicLines()).allSatisfy(cols -> {
            assertThat(cols).hasSize(4);
            assertThat(Integer.parseInt(cols[1])).isPositive();
            assertThat(cols[2]).isIn("delete", "compact");
            assertThat(Long.parseLong(cols[3])).isGreaterThanOrEqualTo(-1);
        });
    }

    @Test
    void bookingStateTopicIsCompacted() throws IOException {
        assertThat(topicLines()).filteredOn(cols -> cols[0].equals(Topics.BOOKINGS_ITINERARY))
                .singleElement().satisfies(cols -> assertThat(cols[2]).isEqualTo("compact"));
    }

    @Test
    void topicsJoinedByTheImpactEngineAreCoPartitioned() throws IOException {
        // Kafka Streams can only join topics with the same partition count.
        var partitions = topicLines().stream().collect(Collectors.toMap(c -> c[0], c -> c[1]));

        assertThat(partitions.get(Topics.DISRUPTIONS_RAW)).isEqualTo(partitions.get(Topics.BOOKINGS_ITINERARY));
    }

    @Test
    void deadLetterNaming() {
        assertThat(Topics.deadLetterOf(Topics.BOOKINGS_IMPACTED)).isEqualTo(Topics.BOOKINGS_IMPACTED_DLT);
    }
}
