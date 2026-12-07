package com.trippulse.contracts;

import com.trippulse.avro.disruption.DisruptionEvent;
import io.confluent.kafka.schemaregistry.avro.AvroSchema;
import io.confluent.kafka.schemaregistry.client.MockSchemaRegistryClient;
import io.confluent.kafka.schemaregistry.client.rest.exceptions.RestClientException;
import io.confluent.kafka.serializers.KafkaAvroDeserializer;
import io.confluent.kafka.serializers.KafkaAvroSerializer;
import org.apache.avro.Schema;
import org.apache.avro.specific.SpecificRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the exact serializer the services use, against an in-memory Schema Registry configured
 * like the real one (BACKWARD compatibility). Proves the schemas register cleanly and that the
 * registry would reject a breaking change before it reaches a topic.
 */
class ConfluentSerdeTest {

    private MockSchemaRegistryClient registry;
    private KafkaAvroSerializer serializer;
    private KafkaAvroDeserializer deserializer;

    static List<SpecificRecord> samples() {
        return SampleEvents.allTopLevel();
    }

    @BeforeEach
    void setUp() throws IOException, RestClientException {
        registry = new MockSchemaRegistryClient();
        registry.updateCompatibility(null, "BACKWARD");
        Map<String, Object> config = Map.of(
                "schema.registry.url", "mock://contracts-test",
                "specific.avro.reader", true);
        serializer = new KafkaAvroSerializer(registry, config);
        deserializer = new KafkaAvroDeserializer(registry, config);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("samples")
    void serializesThroughSchemaRegistryAndBackToSpecificClass(SpecificRecord record) {
        byte[] bytes = serializer.serialize("any.topic", record);

        assertThat(bytes[0]).as("Confluent wire-format magic byte").isZero();
        assertThat(deserializer.deserialize("any.topic", bytes)).isEqualTo(record);
    }

    @Test
    void addingAnOptionalFieldIsAcceptedByTheRegistry() throws Exception {
        String subject = register(DisruptionEvent.getClassSchema());
        Schema evolved = withExtraField(DisruptionEvent.getClassSchema(), true);

        assertThat(registry.testCompatibility(subject, new AvroSchema(evolved))).isTrue();
    }

    @Test
    void addingARequiredFieldIsRejectedByTheRegistry() throws Exception {
        String subject = register(DisruptionEvent.getClassSchema());
        Schema breaking = withExtraField(DisruptionEvent.getClassSchema(), false);

        assertThat(registry.testCompatibility(subject, new AvroSchema(breaking))).isFalse();
    }

    private String register(Schema schema) throws Exception {
        String subject = Topics.DISRUPTIONS_RAW + "-value";
        registry.register(subject, new AvroSchema(schema));
        return subject;
    }

    /** Copy of the schema with one extra string field, with or without a default. */
    private static Schema withExtraField(Schema base, boolean withDefault) {
        List<Schema.Field> fields = new ArrayList<>();
        base.getFields().forEach(f -> fields.add(new Schema.Field(f, f.schema())));
        // A null defaultValue means "no default", which is what makes the change breaking.
        fields.add(new Schema.Field("airlineNotes", Schema.create(Schema.Type.STRING), null, withDefault ? "" : null));
        return Schema.createRecord(base.getName(), base.getDoc(), base.getNamespace(), false, fields);
    }
}
