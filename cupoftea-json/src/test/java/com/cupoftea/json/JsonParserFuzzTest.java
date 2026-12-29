package com.cupoftea.json;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.code_intelligence.jazzer.junit.FuzzTest;
import com.cupoftea.spi.ReadOptions;

/**
 * Jazzer fuzz tests for {@link JsonFormatReader} (runs in fast regression mode during normal
 * {@code mvn verify}; set {@code JAZZER_FUZZ=1} for coverage-guided fuzzing).
 */
class JsonParserFuzzTest {

    private final JsonFormatReader reader = new JsonFormatReader();

    @FuzzTest(maxDuration = "20s")
    void fuzzJsonFormatReader(byte[] data) {
        try {
            reader.read(ReadOptions.builder()
                    .sourceObject(new ByteArrayInputStream(data))
                    .build());
        } catch (IllegalArgumentException expected) {
            // Expected on malformed JSON or inputs violating StreamReadConstraints (includes ImportException)
        }
    }

    @Test
    void regressionSeeds() {
        String[] seeds = {
                "",
                "[]",
                "[{\"a\":1,\"b\":\"text\",\"c\":true,\"d\":null}]",
                "{\"a\":1}\n{\"a\":2}\n",
                "[".repeat(150) + "]".repeat(150),
                "{\"k\":\"" + "a".repeat(1024) + "\"}",
                "{invalid json"
        };
        for (String seed : seeds) {
            fuzzJsonFormatReader(seed.getBytes(StandardCharsets.UTF_8));
        }
    }
}
