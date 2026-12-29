package com.cupoftea.xml;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.code_intelligence.jazzer.junit.FuzzTest;
import com.cupoftea.spi.ReadOptions;

/**
 * Jazzer fuzz tests for {@link XmlFormatReader} (runs in fast regression mode during normal
 * {@code mvn verify}; set {@code JAZZER_FUZZ=1} for coverage-guided fuzzing).
 */
class XmlParserFuzzTest {

    private final XmlFormatReader reader = new XmlFormatReader();

    @FuzzTest(maxDuration = "20s")
    void fuzzXmlFormatReader(byte[] data) {
        try {
            reader.read(ReadOptions.builder()
                    .option("inputStream", new ByteArrayInputStream(data))
                    .build());
        } catch (IllegalArgumentException expected) {
            // Expected on malformed XML or disallowed DTD/XXE declarations (includes ImportException)
        }
    }

    @Test
    void regressionSeeds() {
        String[] seeds = {
                "",
                "<root><row><a>1</a><b>x</b></row></root>",
                "<?xml version=\"1.0\"?><!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><root><row><a>&xxe;</a></row></root>",
                "<root><unclosed>",
                "<a".repeat(200)
        };
        for (String seed : seeds) {
            fuzzXmlFormatReader(seed.getBytes(StandardCharsets.UTF_8));
        }
    }
}
