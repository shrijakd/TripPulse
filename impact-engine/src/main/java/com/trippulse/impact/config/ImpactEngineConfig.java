package com.trippulse.impact.config;

import com.trippulse.observability.TraceHeaders;
import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.contracts.Topics;
import com.trippulse.domain.impact.ImpactAnalyzer;
import com.trippulse.domain.impact.SeverityScorer;
import com.trippulse.impact.adapter.metrics.MicrometerImpactMetrics;
import com.trippulse.impact.adapter.streams.ImpactTopology;
import com.trippulse.impact.adapter.streams.StreamsStateQuery;
import com.trippulse.impact.application.ImpactAssessmentService;
import com.trippulse.impact.application.port.in.ImpactStateQuery;
import com.trippulse.impact.application.port.out.ImpactMetrics;
import com.trippulse.impact.domain.DeduplicationPolicy;
import io.confluent.kafka.streams.serdes.avro.SpecificAvroSerde;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.errors.StreamsUncaughtExceptionHandler.StreamThreadExceptionResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafkaStreams;
import org.springframework.kafka.config.StreamsBuilderFactoryBean;
import org.springframework.kafka.config.StreamsBuilderFactoryBeanConfigurer;
import org.springframework.kafka.core.KafkaAdmin;

import java.time.Clock;
import java.util.Map;

/** Composition root: the only place that knows every layer. */
@Configuration(proxyBeanMethods = false)
@EnableKafkaStreams
class ImpactEngineConfig {

    private static final Logger log = LoggerFactory.getLogger(ImpactEngineConfig.class);

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    ImpactMetrics impactMetrics(MeterRegistry registry) {
        return new MicrometerImpactMetrics(registry);
    }

    @Bean
    ImpactAssessmentService impactAssessmentService(ImpactEngineProperties props, Clock clock, ImpactMetrics metrics) {
        var dedup = props.dedup();
        return new ImpactAssessmentService(
                new DeduplicationPolicy(dedup.quietPeriod(), dedup.escalationDelayStep(), dedup.escalationWindowExtension()),
                new ImpactAnalyzer(props.connectionBuffer(), props.cancellationSlip(), new SeverityScorer()),
                clock, metrics);
    }

    @Bean
    ImpactTopology.TopologySerdes topologySerdes(KafkaProperties kafkaProperties) {
        Map<String, Object> config = kafkaProperties.buildStreamsProperties(null);
        return new ImpactTopology.TopologySerdes(
                avroSerde(DisruptionEvent.class, config),
                avroSerde(BookingItinerary.class, config),
                avroSerde(ImpactedBooking.class, config));
    }

    @Bean
    ImpactTopology impactTopology(StreamsBuilder builder, ImpactAssessmentService service, ImpactMetrics metrics,
                                  ImpactTopology.TopologySerdes serdes, ImpactEngineProperties props, KafkaAdmin admin,
                                  TraceHeaders tracing) {
        if (props.verifyPartitions()) {
            verifyCoPartitioning(admin, props.partitions());
        }
        ImpactTopology topology = new ImpactTopology(service, metrics, serdes, props.partitions(), props.purgeInterval(), tracing);
        topology.addTo(builder);
        return topology;
    }

    /**
     * Fail fast if the two input topics are not partitioned alike. Kafka Streams only checks this
     * for joins it knows about; for this processor-level join a mismatch would silently miss
     * matches instead of failing.
     */
    static void verifyCoPartitioning(KafkaAdmin admin, int expected) {
        Map<String, TopicDescription> topics = admin.describeTopics(Topics.DISRUPTIONS_RAW, Topics.BOOKINGS_ITINERARY);
        topics.forEach((name, description) -> {
            int actual = description.partitions().size();
            if (actual != expected) {
                throw new IllegalStateException("Topic " + name + " has " + actual + " partitions but trippulse.impact"
                        + ".partitions is " + expected + ": disruptions and bookings would not be co-partitioned");
            }
        });
        log.info("Co-partitioning verified: {} and {} have {} partitions",
                Topics.DISRUPTIONS_RAW, Topics.BOOKINGS_ITINERARY, expected);
    }

    /**
     * A bug that throws on every attempt would make a replaced thread fail again forever. Shut the
     * client down instead: health turns DOWN and the orchestrator restarts the pod, loudly.
     */
    @Bean
    StreamsBuilderFactoryBeanConfigurer uncaughtExceptionPolicy() {
        return factory -> factory.setStreamsUncaughtExceptionHandler(e -> {
            log.error("Kafka Streams thread died; shutting down the client", e);
            return StreamThreadExceptionResponse.SHUTDOWN_CLIENT;
        });
    }

    @Bean
    ImpactStateQuery impactStateQuery(StreamsBuilderFactoryBean factory) {
        return new StreamsStateQuery(factory::getKafkaStreams);
    }

    @Bean
    KafkaStreamsHealthIndicator kafkaStreamsHealthIndicator(StreamsBuilderFactoryBean factory) {
        return new KafkaStreamsHealthIndicator(factory);
    }

    private static <T extends SpecificRecord> SpecificAvroSerde<T> avroSerde(Class<T> type, Map<String, Object> config) {
        SpecificAvroSerde<T> serde = new SpecificAvroSerde<>();
        serde.configure(config, false);
        return serde;
    }
}
