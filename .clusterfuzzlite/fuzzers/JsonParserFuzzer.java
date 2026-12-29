import java.io.ByteArrayInputStream;

import com.cupoftea.json.JsonFormatReader;
import com.cupoftea.spi.ReadOptions;

public class JsonParserFuzzer {

    private static final JsonFormatReader READER = new JsonFormatReader();

    public static void fuzzerTestOneInput(byte[] data) {
        try {
            READER.read(ReadOptions.builder()
                    .sourceObject(new ByteArrayInputStream(data))
                    .build());
        } catch (IllegalArgumentException expected) {
            // Expected on malformed JSON or inputs violating StreamReadConstraints.
        }
    }
}
