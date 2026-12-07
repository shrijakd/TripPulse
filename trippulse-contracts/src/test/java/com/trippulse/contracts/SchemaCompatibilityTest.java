package com.trippulse.contracts;

import org.apache.avro.Schema;
import org.apache.avro.SchemaCompatibility;
import org.apache.avro.SchemaCompatibility.SchemaCompatibilityType;
import org.apache.avro.specific.SpecificRecord;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * Build-time guard against breaking schema changes, a step before Schema Registry rejects them at
 * runtime.
 *
 * <p>{@code src/test/resources/schema-baseline} holds the last released version of each schema.
 * The current schema must be BACKWARD compatible with it (a consumer on the new schema can read
 * data written with the old one), which matches the registry's compatibility setting.
 *
 * <p>After a deliberate, compatible change, refresh the snapshots:
 * {@code mvn test -pl trippulse-contracts -Dtrippulse.schemas.updateBaseline=true}
 */
class SchemaCompatibilityTest {

    private static final Path BASELINE_DIR = Path.of("src", "test", "resources", "schema-baseline");
    private static final boolean UPDATE = Boolean.getBoolean("trippulse.schemas.updateBaseline");

    static List<Schema> currentSchemas() {
        return SampleEvents.allTopLevel().stream()
                .map(SpecificRecord::getSchema)
                .distinct()
                .toList();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("currentSchemas")
    void currentSchemaCanReadDataWrittenWithBaseline(Schema current) throws IOException {
        Path baselineFile = BASELINE_DIR.resolve(current.getFullName() + ".avsc");

        if (UPDATE) {
            Files.createDirectories(BASELINE_DIR);
            Files.writeString(baselineFile, current.toString(true).replace("\r\n", "\n") + "\n",StandardCharsets.UTF_8);
            return;
        }
        if (!Files.exists(baselineFile)) {
            fail("No baseline for %s. New schema? Run with -Dtrippulse.schemas.updateBaseline=true and commit %s",
                    current.getFullName(), baselineFile);
        }

        Schema baseline = new Schema.Parser().parse(baselineFile.toFile());
        SchemaCompatibility.SchemaPairCompatibility result =
                SchemaCompatibility.checkReaderWriterCompatibility(current, baseline);

        assertThat(result.getType())
                .withFailMessage(() -> "%s is not BACKWARD compatible with its baseline: %s"
                        .formatted(current.getFullName(), result.getResult().getIncompatibilities()))
                .isEqualTo(SchemaCompatibilityType.COMPATIBLE);
    }
}
