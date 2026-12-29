package com.cupoftea.importers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class CSVImporterDoubleSyntaxTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "0",
            "1",
            "-1",
            "+1",
            "1.",
            "-1.",
            "+1.",
            ".5",
            "-.5",
            "+.5",
            "123.456",
            "1e0",
            "1E0",
            "1.e5",
            ".5e-2",
            "+42.5e+10",
            "-0.001E-99"
    })
    void acceptsValidDoubleSyntax(String input) {
        assertThat(CSVImporter.matchesDoubleSyntax(input))
                .as("expected valid double syntax for '%s'", input)
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "+",
            "-",
            ".",
            "+.",
            "-.",
            "1e",
            "1E",
            "1e+",
            "1e-",
            "-.e1",
            "+.e1",
            ".e1",
            "e1",
            "1.2.3",
            "1e2e3",
            " 1.0",
            "1.0 ",
            "NaN",
            "Infinity",
            "1d",
            "1f",
            "0x1p1"
    })
    void rejectsInvalidDoubleSyntax(String input) {
        assertThat(CSVImporter.matchesDoubleSyntax(input))
                .as("expected invalid double syntax for '%s'", input)
                .isFalse();
    }

    @Test
    void rejectsNullInput() {
        assertThat(CSVImporter.matchesDoubleSyntax(null)).isFalse();
    }

    @Test
    void handlesLongAdversarialInputsInLinearTime() {
        String longValid = "9".repeat(50_000) + "." + "1".repeat(50_000) + "e+10";
        String longInvalidSuffix = "9".repeat(50_000) + "x";
        String longInvalidExponent = "1".repeat(50_000) + "." + "2".repeat(50_000) + "e+";

        long startNanos = System.nanoTime();
        assertThat(CSVImporter.matchesDoubleSyntax(longValid)).isTrue();
        assertThat(CSVImporter.matchesDoubleSyntax(longInvalidSuffix)).isFalse();
        assertThat(CSVImporter.matchesDoubleSyntax(longInvalidExponent)).isFalse();
        long elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000L;

        assertThat(elapsedMillis).isLessThan(1_000L);
    }
}
