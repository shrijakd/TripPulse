package com.trippulse.ingestion.config;

import com.trippulse.ingestion.adapter.in.poll.FlightStatusPoller;
import com.trippulse.ingestion.adapter.out.kafka.KafkaBookingPublisher;
import com.trippulse.ingestion.adapter.out.kafka.KafkaDisruptionPublisher;
import com.trippulse.ingestion.adapter.out.metrics.MicrometerIngestionMetrics;
import com.trippulse.ingestion.adapter.out.redis.RedisReplayGuard;
import com.trippulse.ingestion.application.IngestionService;
import com.trippulse.ingestion.application.port.out.BookingPublisher;
import com.trippulse.ingestion.application.port.out.DisruptionPublisher;
import com.trippulse.ingestion.application.port.out.IngestionMetrics;
import com.trippulse.ingestion.application.port.out.ReplayGuard;
import com.trippulse.ingestion.domain.normalize.DisruptionNormalizer;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.avro.specific.SpecificRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.client.RestClient;

import java.time.Clock;

/**
 * Composition root: the only place that knows which adapter implements which port.
 */
@Configuration(proxyBeanMethods = false)
public class IngestionConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    DisruptionNormalizer disruptionNormalizer(IngestionProperties properties) {
        return new DisruptionNormalizer(properties.feedRules());
    }

    @Bean
    ReplayGuard replayGuard(StringRedisTemplate redis, IngestionProperties properties, MeterRegistry meters) {
        return new RedisReplayGuard(redis, properties.replayGuardTtl(), meters);
    }

    @Bean
    DisruptionPublisher disruptionPublisher(KafkaTemplate<String, SpecificRecord> kafka, IngestionProperties properties) {
        return new KafkaDisruptionPublisher(kafka, properties.publishTimeout());
    }

    @Bean
    BookingPublisher bookingPublisher(KafkaTemplate<String, SpecificRecord> kafka, IngestionProperties properties,
                                      Clock clock) {
        return new KafkaBookingPublisher(kafka, properties.publishTimeout(), clock);
    }

    @Bean
    IngestionMetrics ingestionMetrics(MeterRegistry meters) {
        return new MicrometerIngestionMetrics(meters);
    }

    @Bean
    IngestionService ingestionService(DisruptionNormalizer normalizer, ReplayGuard replayGuard,
                                      DisruptionPublisher publisher, IngestionMetrics metrics, Clock clock) {
        return new IngestionService(normalizer, replayGuard, publisher, metrics, clock);
    }

    @Bean
    @ConditionalOnProperty(name = "trippulse.ingestion.poller.flight-status.enabled", havingValue = "true")
    FlightStatusPoller flightStatusPoller(RestClient.Builder http, IngestionProperties properties,
                                          IngestionService ingest) {
        return new FlightStatusPoller(http.baseUrl(properties.poller().flightStatus().url()).build(), ingest);
    }
}
