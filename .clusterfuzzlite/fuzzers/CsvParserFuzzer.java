import java.io.ByteArrayInputStream;

import com.code_intelligence.jazzer.api.FuzzedDataProvider;
import com.cupoftea.CupOfTea;
import com.cupoftea.importers.CSVImporter;
import com.cupoftea.importers.configurations.CSVImporterConfiguration;

public class CsvParserFuzzer {

    private static final Character[] DELIMITERS = {',', ';', '\t', '|'};

    public static void fuzzerTestOneInput(FuzzedDataProvider data) {
        boolean hasHeaders = data.consumeBoolean();
        boolean inferTypes = data.consumeBoolean();
        char delimiter = data.pickValue(DELIMITERS);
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
            // Expected on malformed or inconsistent CSV inputs.
        }
    }
}
