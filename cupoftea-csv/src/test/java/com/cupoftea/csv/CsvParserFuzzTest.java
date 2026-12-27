package com.cupoftea.csv;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.code_intelligence.jazzer.api.FuzzedDataProvider;
import com.code_intelligence.jazzer.junit.FuzzTest;
import com.cupoftea.CupOfTea;
import com.cupoftea.importers.CSVImporter;
import com.cupoftea.importers.configurations.CSVImporterConfiguration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Jazzer fuzz tests for {@link CSVImporter} (runs in fast regression mode during normal
 * {@code mvn verify}; set {@code JAZZER_FUZZ=1} for coverage-guided fuzzing).
 */
class CsvParserFuzzTest {

    @FuzzTest(maxDuration = "20s")
    void fuzzCsvImporter(FuzzedDataProvider data) {
        boolean hasHeaders = data.consumeBoolean();
        boolean inferTypes = data.consumeBoolean();
        char delimiter = data.pickValue(new Character[]{',', ';', '\t', '|'});
        byte[] payload = data.consumeRemainingAsBytes();

        CSVImporterConfiguration config = new CSVImporterConfiguration();
        config.setHasHeaders(hasHeaders);
        config.setInferTypes(inferTypes);
        config.setDelimiter(delimiter);

        CupOfTea df = new CupOfTea();
        CSVImporter importer = new CSVImporter(df, config);
        try {
            importer.importFromInputStream(new ByteArrayInputStream(payload), "fuzz.csv");
        } catch (IllegalArgumentException expected) {
            // Expected on malformed or inconsistent CSV inputs (includes ImportException & CsvParseException)
        }
    }

    @Test
    void regressionSeedsAndLinearTimeDoubleCheck() {
        String[] seeds = {
                "",
                "a,b,c\n1,2,3\n",
                "\"unterminated,quote\n1,2",
                "h1,h2\n1,2,3,4\n",
                "col\n" + "1".repeat(10_000) + "a\n",
                "=CMD|' /C calc'!A0,+1+1,-2+3,@SUM(A1:A2)\n1,2,3,4\n"
        };

        for (String seed : seeds) {
            CSVImporterConfiguration config = new CSVImporterConfiguration();
            config.setInferTypes(true);
            CupOfTea df = new CupOfTea();
            try {
                new CSVImporter(df, config).importFromInputStream(
                        new ByteArrayInputStream(seed.getBytes(StandardCharsets.UTF_8)), "seed.csv");
            } catch (IllegalArgumentException expected) {
                // Expected on malformed seed inputs
            }
        }

        // Verify ReDoS-safe double literal parsing completes in linear time on long adversarial input
        long startNanos = System.nanoTime();
        CupOfTea df = new CupOfTea();
        CSVImporterConfiguration config = new CSVImporterConfiguration();
        config.setInferTypes(true);
        String adversarial = "num\n" + "9".repeat(50_000) + "x\n";
        new CSVImporter(df, config).importFromInputStream(
                new ByteArrayInputStream(adversarial.getBytes(StandardCharsets.UTF_8)), "redos.csv");
        long elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000L;
        assertThat(elapsedMillis).isLessThan(5_000L);
    }
}
