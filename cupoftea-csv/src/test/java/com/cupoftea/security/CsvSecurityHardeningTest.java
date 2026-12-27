package com.cupoftea.security;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.cupoftea.CupOfTea;
import com.cupoftea.csv.CsvFormatReader;
import com.cupoftea.csv.CsvFormatWriter;
import com.cupoftea.exceptions.ExportException;
import com.cupoftea.exceptions.ImportException;
import com.cupoftea.exporters.CSVExporter;
import com.cupoftea.exporters.configurations.CSVExporterConfiguration;
import com.cupoftea.spi.ReadOptions;
import com.cupoftea.spi.WriteOptions;
import com.cupoftea.table.DataFrame;
import com.cupoftea.table.vector.IntColumnVector;
import com.cupoftea.table.vector.StringColumnVector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class CsvSecurityHardeningTest {

    @Test
    void formulaSanitizationDefaultsToFalseAndNeutralizesCellsAndHeaders() {
        assertFalse(new CSVExporterConfiguration().isSanitizeFormulas());

        StringColumnVector textCol = new StringColumnVector("=HDR", 4, true);
        textCol.appendString("=HYPERLINK(\"http://evil\")");
        textCol.appendString("+1");
        textCol.appendString("-2");
        textCol.appendString("@SUM(A1)");

        IntColumnVector numCol = new IntColumnVector("num", 4, false);
        numCol.appendInt(-10);
        numCol.appendInt(5);
        numCol.appendInt(0);
        numCol.appendInt(42);

        CupOfTea cot = new CupOfTea(new DataFrame(List.of(textCol, numCol)));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CSVExporterConfiguration config = new CSVExporterConfiguration()
                .setDelimiter(",")
                .setLineEndString("\n")
                .setSanitizeFormulas(true);

        new CSVExporter(cot).exportToOutputStream(out, config);
        String csv = out.toString(StandardCharsets.UTF_8);

        String expected = """
                '=HDR,num
                '=HYPERLINK("http://evil"),-10
                '+1,5
                '-2,0
                '@SUM(A1),42
                """;
        assertEquals(expected, csv);
    }

    @Test
    void formulaSanitizationWorksOnParallelChunkedExportPath(@TempDir Path tempDir) throws Exception {
        int rows = 17_000; // Exceeds PARALLEL_ROW_THRESHOLD (16_384)
        StringColumnVector textCol = new StringColumnVector("=FORMULA_COL", rows, true);
        IntColumnVector numCol = new IntColumnVector("num", rows, false);

        for (int i = 0; i < rows; i++) {
            if (i == 0) {
                textCol.appendString("=CMD|' /C calc'!A0");
            } else if (i == 1) {
                textCol.appendString("+2+3");
            } else if (i == rows - 1) {
                textCol.appendString("@SUM(1,2)");
            } else {
                textCol.appendString("safe");
            }
            numCol.appendInt(-i);
        }

        CupOfTea cot = new CupOfTea(new DataFrame(List.of(textCol, numCol)));
        File outFile = tempDir.resolve("parallel-sanitized.csv").toFile();
        CSVExporterConfiguration config = new CSVExporterConfiguration()
                .setDelimiter(",")
                .setLineEndString("\n")
                .setSanitizeFormulas(true);

        new CSVExporter(cot).exportToCsv(outFile, config);

        List<String> lines = Files.readAllLines(outFile.toPath(), StandardCharsets.UTF_8);
        assertEquals(rows + 1, lines.size());
        assertEquals("'=FORMULA_COL,num", lines.get(0));
        assertEquals("'=CMD|' /C calc'!A0,0", lines.get(1));
        assertEquals("'+2+3,-1", lines.get(2));
        assertEquals("safe,-2", lines.get(3));
        assertEquals("'@SUM(1,2),-" + (rows - 1), lines.get(rows));
    }

    @Test
    void csvFormatReaderAndWriterRedactStorageUriSecrets() {
        URI secretUri = URI.create(
                "unsupported://alice:csvSecret@bucket.internal/data.csv?X-Amz-Signature=sig123&token=tok456"
        );

        CsvFormatReader reader = new CsvFormatReader();
        ImportException readEx = assertThrows(
                ImportException.class,
                () -> reader.read(ReadOptions.builder().uri(secretUri).build())
        );
        assertFalse(readEx.getMessage().contains("csvSecret"));
        assertFalse(readEx.getMessage().contains("sig123"));
        assertFalse(readEx.getMessage().contains("tok456"));
        assertTrue(readEx.getMessage().contains("bucket.internal/data.csv"));

        StringColumnVector col = new StringColumnVector("a", 1, true);
        col.appendString("x");
        DataFrame df = new DataFrame(List.of(col));
        CsvFormatWriter writer = new CsvFormatWriter();
        ExportException writeEx = assertThrows(
                ExportException.class,
                () -> writer.write(df, WriteOptions.builder().uri(secretUri).build())
        );
        assertFalse(writeEx.getMessage().contains("csvSecret"));
        assertFalse(writeEx.getMessage().contains("sig123"));
        assertFalse(writeEx.getMessage().contains("tok456"));
        assertTrue(writeEx.getMessage().contains("bucket.internal/data.csv"));
    }
}
