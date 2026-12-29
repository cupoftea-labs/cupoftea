import java.io.ByteArrayInputStream;

import com.cupoftea.spi.ReadOptions;
import com.cupoftea.xml.XmlFormatReader;

public class XmlParserFuzzer {

    private static final XmlFormatReader READER = new XmlFormatReader();

    public static void fuzzerTestOneInput(byte[] data) {
        try {
            READER.read(ReadOptions.builder()
                    .option("inputStream", new ByteArrayInputStream(data))
                    .build());
        } catch (IllegalArgumentException expected) {
            // Expected on malformed XML or disallowed DTD/XXE declarations.
        }
    }
}
