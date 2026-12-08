package com.trippulse.orchestrator.config;

import com.trippulse.observability.ContextPropagation;
import com.trippulse.observability.TraceHeaders;
import com.trippulse.orchestrator.adapter.in.kafka.ImpactedBookingListener;
import com.trippulse.orchestrator.adapter.out.metrics.MicrometerSagaMetrics;
import com.trippulse.orchestrator.adapter.out.outbox.AvroOutboxEncoder;
import com.trippulse.orchestrator.adapter.out.outbox.OutboxHealthIndicator;
import com.trippulse.orchestrator.adapter.out.outbox.OutboxRelay;
import com.trippulse.orchestrator.adapter.out.persistence.JdbcSagaRepository;
import com.trippulse.orchestrator.adapter.out.redis.RedisBookingLocks;
import com.trippulse.orchestrator.adapter.out.redis.RedisImpactDeduplicator;
import com.trippulse.orchestrator.adapter.out.supplier.HttpSupplierGateway;
import com.trippulse.orchestrator.application.ImpactIntakeService;
import com.trippulse.orchestrator.application.OrchestratorSettings;
import com.trippulse.orchestrator.application.SagaAdministrationService;
import com.trippulse.orchestrator.application.SagaDispatcher;
import com.trippulse.orchestrator.application.SagaExecutor;
import com.trippulse.orchestrator.application.port.in.AcceptImpactUseCase;
import com.trippulse.orchestrator.application.port.in.SagaAdministration;
import com.trippulse.orchestrator.application.port.out.BookingLocks;
import com.trippulse.orchestrator.application.port.out.ImpactDeduplicator;
import com.trippulse.orchestrator.application.port.out.SagaMetrics;
import com.trippulse.orchestrator.application.port.out.SagaRepository;
import com.trippulse.orchestrator.application.port.out.SupplierGateway;
import com.trippulse.orchestrator.domain.ChangePlanner;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.avro.specific.SpecificRecordBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Clock;
import java.util.concurrent.Executors;

/** Composition root: wires the plain-Java application core to its adapters. */
@Configuration(proxyBeanMethods = false)
class OrchestratorConfig {

    private static final Logger log = LoggerFactory.getLogger(OrchestratorConfig.class);

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    OrchestratorSettings orchestratorSettings(OrchestratorProperties p) {
        return new OrchestratorSettings(p.maxStepAttempts(), p.maxCompensationAttempts(), p.initialBackoff(),
                p.maxBackoff(), p.maxAutoChanges(), p.alternativesLimit());
    }

    @Bean
    SagaMetrics sagaMetrics(MeterRegistry meters) {
        return new MicrometerSagaMetrics(meters);
    }

    @Bean
    SagaRepository sagaRepository(JdbcClient jdbc, TransactionTemplate tx, TraceHeaders tracing) {
        return new JdbcSagaRepository(jdbc, tx, new AvroOutboxEncoder(tracing::current));
    }

    @Bean
    SupplierGateway supplierGateway(OrchestratorProperties p, RestClient.Builder builder) {
        // HTTP/1.1 with keep-alive: the JDK client otherwise tries an h2c upgrade on cleartext
        // connections, which Tomcat declines, before settling on HTTP/1.1 anyway.
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(p.supplier().connectTimeout())
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(p.supplier().readTimeout());
        return new HttpSupplierGateway(builder.baseUrl(p.supplier().baseUrl()).requestFactory(factory).build());
    }

    @Bean
    ImpactDeduplicator impactDeduplicator(StringRedisTemplate redis, OrchestratorProperties p, MeterRegistry meters) {
        return new RedisImpactDeduplicator(redis, p.idempotencyTtl(), meters);
    }

    @Bean
    BookingLocks bookingLocks(StringRedisTemplate redis, OrchestratorProperties p, MeterRegistry meters) {
        return new RedisBookingLocks(redis, p.lockTtl(), meters);
    }

    @Bean
    SagaExecutor sagaExecutor(SagaRepository repository, SupplierGateway suppliers, OrchestratorSettings settings,
                              OrchestratorProperties p, SagaMetrics metrics, Clock clock) {
        return new SagaExecutor(repository, suppliers, new ChangePlanner(p.searchHorizon(), p.candidatesPerItem()),
                settings, metrics, clock);
    }

    @Bean(destroyMethod = "close")
    SagaDispatcher sagaDispatcher(SagaRepository repository, SagaExecutor executor, BookingLocks locks, SagaMetrics metrics,
                                  Clock clock, OrchestratorProperties p) {
        // Propagating: a saga started by a Kafka record runs inside that record's trace.
        return new SagaDispatcher(repository, executor, locks, metrics, clock,
                ContextPropagation.propagating(Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("saga-", 0).factory())),
                p.maxConcurrentSagas());
    }

    @Bean
    AcceptImpactUseCase acceptImpactUseCase(SagaRepository repository, ImpactDeduplicator deduplicator,
                                            SagaDispatcher dispatcher, SagaMetrics metrics, Clock clock) {
        return new ImpactIntakeService(repository, deduplicator, dispatcher, metrics, clock);
    }

    @Bean
    SagaAdministration sagaAdministration(SagaRepository repository, SagaDispatcher dispatcher, SagaMetrics metrics,
                                          Clock clock) {
        return new SagaAdministrationService(repository, dispatcher, metrics, clock);
    }

    @Bean
    ImpactedBookingListener impactedBookingListener(AcceptImpactUseCase intake) {
        return new ImpactedBookingListener(intake);
    }

    @Bean
    OutboxRelay outboxRelay(JdbcClient jdbc, TransactionTemplate tx, KafkaTemplate<String, SpecificRecordBase> outboxKafkaTemplate,
                            TraceHeaders tracing, Clock clock, OrchestratorProperties p, MeterRegistry meters) {
        return new OutboxRelay(jdbc, tx, outboxKafkaTemplate, tracing, clock, p.outbox().batchSize(),
                p.outbox().sendTimeout(), meters);
    }

    @Bean
    OutboxHealthIndicator outboxHealthIndicator(OutboxRelay relay, OrchestratorProperties p) {
        return new OutboxHealthIndicator(relay, p.outbox().healthLagThreshold());
    }

    @Bean
    OrchestratorJobs orchestratorJobs(OutboxRelay relay, SagaDispatcher dispatcher, Clock clock, OrchestratorProperties p) {
        return new OrchestratorJobs(relay, dispatcher, clock, p);
    }

    /** The background loops: outbox relay, recovery scan and outbox clean-up. */
    static final class OrchestratorJobs {

        private final OutboxRelay relay;
        private final SagaDispatcher dispatcher;
        private final Clock clock;
        private final OrchestratorProperties props;

        OrchestratorJobs(OutboxRelay relay, SagaDispatcher dispatcher, Clock clock, OrchestratorProperties props) {
            this.relay = relay;
            this.dispatcher = dispatcher;
            this.clock = clock;
            this.props = props;
        }

        @Scheduled(fixedDelayString = "${trippulse.orchestrator.outbox.poll-interval:100ms}")
        void relayOutbox() {
            relay.relay();
        }

        /** Picks up sagas waiting for a retry and sagas whose worker died. */
        @Scheduled(fixedDelayString = "${trippulse.orchestrator.recovery-interval:500ms}",
                initialDelayString = "${trippulse.orchestrator.recovery-interval:500ms}")
        void recover() {
            try {
                dispatcher.recover(props.recoveryBatch());
            } catch (RuntimeException e) {
                log.warn("Recovery scan failed: {}", e.toString());
            }
        }

        @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT5M")
        void purgeOutbox() {
            int deleted = relay.purgePublishedBefore(clock.instant().minus(props.outbox().retention()));
            if (deleted > 0) {
                log.info("Purged {} published outbox events", deleted);
            }
        }
    }
}
