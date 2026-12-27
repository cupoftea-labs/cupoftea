package com.cupoftea.security;

import org.junit.jupiter.api.Test;

import com.cupoftea.exceptions.ImportException;
import com.cupoftea.json.JsonFormatReader;
import com.cupoftea.spi.ReadOptions;
import com.cupoftea.table.interfaces.IDataFrame;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonSecurityHardeningTest {

    @Test
    void rejectsExcessivelyDeeplyNestedJson() {
        int depth = JsonFormatReader.DEFAULT_MAX_NESTING_DEPTH + 25;
        StringBuilder sb = new StringBuilder();
        sb.append("[{\"nested\":");
        for (int i = 0; i < depth; i++) {
            sb.append("{\"a\":");
        }
        sb.append("1");
        for (int i = 0; i < depth; i++) {
            sb.append("}");
        }
        sb.append("}]");

        JsonFormatReader reader = new JsonFormatReader();
        ReadOptions options = ReadOptions.builder().text(sb.toString()).build();
        assertThrows(ImportException.class, () -> reader.read(options));
    }

    @Test
    void parsesNormalNestedJsonWithinLimits() {
        String json = "[{\"id\":1,\"meta\":{\"level1\":{\"level2\":\"ok\"}}}]";
        JsonFormatReader reader = new JsonFormatReader();
        IDataFrame df = reader.read(ReadOptions.builder().text(json).build());
        assertEquals(1, df.size());
    }

    @Test
    void malformedJsonErrorsSanitizeControlCharsWithoutOverRedactingDiagnostics() {
        String malformed = "[{\"id\": \r\n INVALID_TOKEN}]";
        JsonFormatReader reader = new JsonFormatReader();
        ImportException ex = assertThrows(
                ImportException.class,
                () -> reader.read(ReadOptions.builder().text(malformed).build())
        );
        assertFalse(ex.getMessage().contains("\r"));
        assertFalse(ex.getMessage().contains("\n"));
        assertTrue(ex.getMessage().contains("Failed to read JSON:"));
    }
}
