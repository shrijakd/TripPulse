package com.trippulse.impact.adapter.streams;

import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.streams.errors.DeserializationExceptionHandler.DeserializationHandlerResponse;
import org.apache.kafka.streams.errors.ErrorHandlerContext;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DeadLetterDeserializationHandlerTest {

    private static final ErrorHandlerContext NO_CONTEXT = null;   // the handler does not use it

    private final SerializationException poison = new SerializationException("Unknown magic byte!");

    private static ConsumerRecord<byte[], byte[]> record(String topic) {
        ConsumerRecord<byte[], byte[]> r = new ConsumerRecord<>(topic, 7, 42L,
                "LOC:FCO".getBytes(StandardCharsets.UTF_8), new byte[]{1, 2, 3});
        r.headers().add(TripPulseHeaders.CORRELATION_ID, "trace-9".getBytes(StandardCharsets.UTF_8));
        return r;
    }

    private static String header(ProducerRecord<byte[], byte[]> r, String name) {
        return new String(r.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
    }

    @Test
    void poisonAlertIsCopiedToTheDeadLetterTopicAndSkipped() {
        MockProducer<byte[], byte[]> producer = new MockProducer<>(true, new ByteArraySerializer(), new ByteArraySerializer());
        DeadLetterDeserializationHandler handler = new DeadLetterDeserializationHandler(producer);
        handler.configure(Map.of());

        var response = handler.handle(NO_CONTEXT, record(Topics.DISRUPTIONS_RAW), poison);

        assertThat(response).isEqualTo(DeserializationHandlerResponse.CONTINUE);
        assertThat(producer.history()).hasSize(1);
        ProducerRecord<byte[], byte[]> dlt = producer.history().getFirst();
        assertThat(dlt.topic()).isEqualTo(Topics.DISRUPTIONS_RAW_DLT);
        assertThat(dlt.key()).isEqualTo("LOC:FCO".getBytes(StandardCharsets.UTF_8));
        assertThat(dlt.value()).as("bytes untouched").containsExactly(1, 2, 3);
        assertThat(header(dlt, TripPulseHeaders.DLT_REASON)).isEqualTo("SerializationException: Unknown magic byte!");
        assertThat(header(dlt, DeadLetterDeserializationHandler.ORIGINAL_TOPIC)).isEqualTo(Topics.DISRUPTIONS_RAW);
        assertThat(header(dlt, DeadLetterDeserializationHandler.ORIGINAL_PARTITION)).isEqualTo("7");
        assertThat(header(dlt, DeadLetterDeserializationHandler.ORIGINAL_OFFSET)).isEqualTo("42");
        assertThat(header(dlt, TripPulseHeaders.CORRELATION_ID)).isEqualTo("trace-9");
    }

    @Test
    void poisonOnOtherTopicsIsSkippedWithoutADeadLetter() {
        MockProducer<byte[], byte[]> producer = new MockProducer<>(true, new ByteArraySerializer(), new ByteArraySerializer());

        var response = new DeadLetterDeserializationHandler(producer).handle(NO_CONTEXT, record(Topics.BOOKINGS_ITINERARY), poison);

        assertThat(response).isEqualTo(DeserializationHandlerResponse.CONTINUE);
        assertThat(producer.history()).isEmpty();
    }

    @Test
    void ifTheDeadLetterCannotBeWrittenTheEngineStopsRatherThanLoseTheRecord() {
        MockProducer<byte[], byte[]> producer = new MockProducer<>(false, new ByteArraySerializer(), new ByteArraySerializer());
        DeadLetterDeserializationHandler handler = new DeadLetterDeserializationHandler(producer);
        Thread failer = Thread.ofVirtual().start(() -> {
            while (producer.history().isEmpty()) {
                Thread.onSpinWait();
            }
            producer.errorNext(new org.apache.kafka.common.errors.TimeoutException("broker down"));
        });

        var response = handler.handle(NO_CONTEXT, record(Topics.DISRUPTIONS_RAW), poison);

        assertThat(response).isEqualTo(DeserializationHandlerResponse.FAIL);
        failer.interrupt();
    }
}
