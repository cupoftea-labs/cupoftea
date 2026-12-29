package com.cupoftea.yaml;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.code_intelligence.jazzer.junit.FuzzTest;
import com.cupoftea.CupOfTea;
import com.cupoftea.importers.YamlImporter;

/**
 * Jazzer fuzz tests for {@link YamlImporter} (runs in fast regression mode during normal
 * {@code mvn verify}; set {@code JAZZER_FUZZ=1} for coverage-guided fuzzing).
 */
class YamlParserFuzzTest {

    @FuzzTest(maxDuration = "20s")
    void fuzzYamlImporter(byte[] data) {
        String yaml = new String(data, StandardCharsets.UTF_8);
        CupOfTea df = new CupOfTea();
        YamlImporter importer = new YamlImporter(df);
        try {
            importer.importFromYaml(yaml);
        } catch (IllegalArgumentException expected) {
            // Expected on malformed YAML, unsafe tags, duplicate keys, or alias/depth limit violations
        }
    }

    @Test
    void regressionSeeds() {
        String[] seeds = {
                "",
                "- a: 1\n  b: hello\n- a: 2\n  b: world\n",
                "!!javax.script.ScriptEngineManager [!!java.net.URLClassLoader [[!!java.net.URL [\"http://127.0.0.1/\"]]]]",
                "a: &a [1, 2, 3]\nb: [*a, *a, *a, *a, *a]\n",
                "- a: 1\n  a: 2\n",
                "[".repeat(100) + "]".repeat(100)
        };
        for (String seed : seeds) {
            fuzzYamlImporter(seed.getBytes(StandardCharsets.UTF_8));
        }
    }
}
