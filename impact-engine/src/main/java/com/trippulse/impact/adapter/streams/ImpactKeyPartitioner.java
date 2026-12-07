package com.trippulse.impact.adapter.streams;

import com.trippulse.avro.booking.BookingItinerary;
import org.apache.kafka.common.utils.Utils;
import org.apache.kafka.streams.processor.StreamPartitioner;

import java.nio.charset.StandardCharsets;

/**
 * Partitions index updates (key {@code impactKey \0 bookingId}) by the impact key alone, with the
 * same murmur2 hash the producer's default partitioner applies to a String key.
 *
 * <p>This is what makes the join local. The ingestion service publishes {@code disruptions.raw}
 * keyed by impact key with the default partitioner, so the alert for {@code LOC:FCO} and every
 * booking indexed under {@code LOC:FCO} land on the same partition number, which Kafka Streams
 * assigns to the same task and the same state stores. The default partitioner would hash the
 * whole composite key and scatter a key's bookings across partitions.
 */
public final class ImpactKeyPartitioner implements StreamPartitioner<String, BookingItinerary> {

    @Override
    public Integer partition(String topic, String key, BookingItinerary value, int numPartitions) {
        return partitionFor(StateKeys.impactKeyOf(key), numPartitions);
    }

    /** Partition the producer's default partitioner picks for a String key. */
    public static int partitionFor(String impactKey, int numPartitions) {
        return Utils.toPositive(Utils.murmur2(impactKey.getBytes(StandardCharsets.UTF_8))) % numPartitions;
    }
}
