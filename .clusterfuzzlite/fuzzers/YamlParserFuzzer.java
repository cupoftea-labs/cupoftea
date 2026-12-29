import java.nio.charset.StandardCharsets;

import com.cupoftea.CupOfTea;
import com.cupoftea.importers.YamlImporter;

public class YamlParserFuzzer {

    public static void fuzzerTestOneInput(byte[] data) {
        String yaml = new String(data, StandardCharsets.UTF_8);
        CupOfTea df = new CupOfTea();
        YamlImporter importer = new YamlImporter(df);
        try {
            importer.importFromYaml(yaml);
        } catch (IllegalArgumentException expected) {
            // Expected on malformed YAML, unsafe tags, duplicate keys, or alias/depth limits.
        }
    }
}
