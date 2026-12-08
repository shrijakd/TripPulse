package com.trippulse.comms.config;

import com.trippulse.observability.ContextPropagation;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trippulse.avro.comms.CommunicationGenerated;
import com.trippulse.comms.adapter.in.kafka.OutcomeListener;
import com.trippulse.comms.adapter.out.ai.DisabledMessageDrafter;
import com.trippulse.comms.adapter.out.ai.SpringAiMessageDrafter;
import com.trippulse.comms.adapter.out.kafka.KafkaCommunicationPublisher;
import com.trippulse.comms.adapter.out.metrics.MicrometerCommsMetrics;
import com.trippulse.comms.adapter.out.persistence.JdbcCommunicationRepository;
import com.trippulse.comms.application.CommsSettings;
import com.trippulse.comms.application.CommunicationService;
import com.trippulse.comms.application.port.out.CommsMetrics;
import com.trippulse.comms.application.port.out.CommunicationPublisher;
import com.trippulse.comms.application.port.out.CommunicationRepository;
import com.trippulse.comms.application.port.out.MessageDrafter;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Clock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Wires the hexagon: adapters around the application service. */
@Configuration(proxyBeanMethods = false)
class CommsConfig {

    private static final Logger log = LoggerFactory.getLogger(CommsConfig.class);

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * The Spring AI ChatModel of whichever provider spring.ai.model.chat selects, or the disabled
     * drafter when it is "none" (no ChatModel bean exists then).
     */
    @Bean
    MessageDrafter messageDrafter(ObjectProvider<ChatModel> chatModel, Environment env,
                                  @Value("classpath:prompts/system.st") Resource systemPrompt,
                                  @Value("classpath:prompts/user.st") Resource userPrompt) {
        ChatModel model = chatModel.getIfUnique();
        if (model == null) {
            log.info("No LLM provider configured (spring.ai.model.chat=none): every message uses the template");
            return new DisabledMessageDrafter();
        }
        String provider = env.getProperty("spring.ai.model.chat", "unknown");
        String modelName = env.getProperty("spring.ai." + provider + ".chat.options.model", "default");
        log.info("Drafting messages with {}/{}", provider, modelName);
        return new SpringAiMessageDrafter(model, provider, modelName, systemPrompt, userPrompt);
    }

    @Bean
    CircuitBreaker llmCircuitBreaker(CommsProperties props, MeterRegistry registry) {
        CommsProperties.Breaker b = props.llm().breaker();
        CircuitBreaker breaker = CircuitBreaker.of("llm", CircuitBreakerConfig.custom()
                .failureRateThreshold(b.failureRateThreshold())
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(b.slidingWindowSize())
                .minimumNumberOfCalls(b.minimumNumberOfCalls())
                .waitDurationInOpenState(b.waitInOpenState())
                .permittedNumberOfCallsInHalfOpenState(2)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .build());
        breaker.getEventPublisher().onStateTransition(e -> log.warn("LLM circuit breaker: {}", e.getStateTransition()));
        Gauge.builder("trippulse.comms.llm.breaker.open", breaker,
                        cb -> cb.getState() == CircuitBreaker.State.OPEN ? 1 : 0)
                .description("1 while the LLM is being skipped").register(registry);
        return breaker;
    }

    /** LLM calls run here so the listener thread can stop waiting at the deadline. */
    @Bean(destroyMethod = "shutdownNow")
    ExecutorService llmExecutor() {
        // Propagating: the model call shows up inside the trace of the outcome that asked for it.
        return ContextPropagation.propagating(Executors.newVirtualThreadPerTaskExecutor());
    }

    @Bean
    CommunicationRepository communicationRepository(JdbcClient jdbc, ObjectMapper json) {
        return new JdbcCommunicationRepository(jdbc, json);
    }

    @Bean
    CommunicationPublisher communicationPublisher(KafkaTemplate<String, CommunicationGenerated> commsKafkaTemplate,
                                                  CommsProperties props) {
        return new KafkaCommunicationPublisher(commsKafkaTemplate, props.sendTimeout());
    }

    @Bean
    CommsMetrics commsMetrics(MeterRegistry registry) {
        return new MicrometerCommsMetrics(registry);
    }

    @Bean
    CommunicationService communicationService(MessageDrafter drafter, CommunicationRepository repository,
                                              CommunicationPublisher publisher, CommsMetrics metrics,
                                              CircuitBreaker llmCircuitBreaker, ExecutorService llmExecutor,
                                              CommsProperties props, Clock clock) {
        return new CommunicationService(drafter, repository, publisher, metrics, llmCircuitBreaker, llmExecutor,
                new CommsSettings(props.llm().timeout(), props.channel(), props.skipNoActionNeeded()), clock);
    }

    @Bean
    @ConditionalOnProperty(name = "trippulse.comms.listener-enabled", havingValue = "true", matchIfMissing = true)
    OutcomeListener outcomeListener(CommunicationService service) {
        return new OutcomeListener(service);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.ai.model.anthropic.autoconfigure.AnthropicChatProperties")
    @ConditionalOnProperty(name = "trippulse.comms.llm.sampling-parameters", havingValue = "false", matchIfMissing = true)
    static class Anthropic {

        /** Static: a BeanPostProcessor must exist before the beans it processes are created. */
        @Bean
        static AnthropicSamplingDefaults anthropicSamplingDefaults() {
            return new AnthropicSamplingDefaults();
        }
    }
}
