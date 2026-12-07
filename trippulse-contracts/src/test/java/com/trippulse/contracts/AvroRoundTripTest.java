package com.trippulse.contracts;

import com.trippulse.avro.common.DisruptionType;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.disruption.FlightStatusDetails;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericDatumWriter;
import org.apache.avro.generic.GenericRecord;
import org.apache.avro.io.BinaryEncoder;
import org.apache.avro.io.DecoderFactory;
import org.apache.avro.io.EncoderFactory;
import org.apache.avro.specific.SpecificDatumReader;
import org.apache.avro.specific.SpecificDatumWriter;
import org.apache.avro.specific.SpecificRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AvroRoundTripTest {

    static List<SpecificRecord> samples() {
        return SampleEvents.allTopLevel();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("samples")
    void everyContractSurvivesBinaryRoundTrip(SpecificRecord record) throws IOException {
        assertThat(roundTrip(record, record.getSchema())).isEqualTo(record);
    }

    @Test
    void detailsUnionKeepsItsConcreteBranch() throws IOException {
        DisruptionEvent back = roundTrip(SampleEvents.flightDelay(), DisruptionEvent.getClassSchema());

        assertThat(back.getDetails()).isInstanceOfSatisfying(FlightStatusDetails.class,
                d -> assertThat(d.getDelayMinutes()).isEqualTo(180));
    }

    @Test
    void builderRejectsMissingRequiredFields() {
        assertThatThrownBy(() -> DisruptionEvent.newBuilder().setEventId("x").build())
                .isInstanceOf(org.apache.avro.AvroRuntimeException.class);
    }

    @Test
    void unknownEnumSymbolFromNewerWriterFallsBackToDefault() throws IOException {
        // A newer producer adds TRAIN_STRIKE. An older consumer must not crash: it reads UNKNOWN.
        Schema newerEnum = Schema.createEnum("DisruptionType", null, "com.trippulse.avro.common",
                List.of("UNKNOWN", "FLIGHT_DELAY", "FLIGHT_CANCELLATION", "SEVERE_WEATHER", "AIRPORT_CLOSURE",
                        "SUPPLIER_CLOSURE", "TRAIN_STRIKE"), "UNKNOWN");
        Schema wrapper = Schema.createRecord("Probe", null, "test", false,
                List.of(new Schema.Field("type", newerEnum)));
        GenericRecord written = new GenericData.Record(wrapper);
        written.put("type", new GenericData.EnumSymbol(newerEnum, "TRAIN_STRIKE"));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        BinaryEncoder encoder = EncoderFactory.get().binaryEncoder(out, null);
        new GenericDatumWriter<GenericRecord>(wrapper).write(written, encoder);
        encoder.flush();

        Schema readerWrapper = Schema.createRecord("Probe", null, "test", false,
                List.of(new Schema.Field("type", DisruptionType.getClassSchema())));
        GenericRecord read = new org.apache.avro.generic.GenericDatumReader<GenericRecord>(wrapper, readerWrapper)
                .read(null, DecoderFactory.get().binaryDecoder(out.toByteArray(), null));

        assertThat(read.get("type")).hasToString("UNKNOWN");
    }

    @SuppressWarnings("unchecked")
    private static <T extends SpecificRecord> T roundTrip(T record, Schema schema) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        BinaryEncoder encoder = EncoderFactory.get().binaryEncoder(out, null);
        new SpecificDatumWriter<T>(schema).write(record, encoder);
        encoder.flush();
        return (T) new SpecificDatumReader<T>(schema).read(null, DecoderFactory.get().binaryDecoder(out.toByteArray(), null));
    }
}
