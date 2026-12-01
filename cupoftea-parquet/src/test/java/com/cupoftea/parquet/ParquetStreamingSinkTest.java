package com.cupoftea.parquet;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.cupoftea.CupOfTea;
import com.cupoftea.table.Aggregation;
import com.cupoftea.table.Schema;

class ParquetStreamingSinkTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("Streaming Parquet sink writes multi-batch lazy plan without full collect")
    void streamingParquetSinkRoundTrip() {
        CupOfTea input = new CupOfTea(Schema.of("id", Integer.class, "grp", String.class, "val", Double.class));
        for (int i = 1; i <= 300; i++) {
            input.addRow(Map.of("id", i, "grp", "G" + (i % 3), "val", i * 2.0));
        }

        File inFile = tempDir.resolve("input.parquet").toFile();
        File outFile = tempDir.resolve("output.parquet").toFile();
        input.write().parquet(inFile);

        CupOfTea.scan()
                .batchSize(75)
                .parquet(inFile)
                .filter("id", v -> ((Number) v).intValue() > 50)
                .select("id", "val")
                .write()
                .parquet(outFile);

        CupOfTea readBack = CupOfTea.read().parquet(outFile);
        assertThat(readBack.size()).isEqualTo(250);
        assertThat(readBack.getHeaders()).extracting(c -> c.columnName()).containsExactly("id", "val");
        assertThat(((Number) readBack.getRow(0).get("id")).intValue()).isEqualTo(51);
        assertThat(((Number) readBack.getRow(249).get("val")).doubleValue()).isEqualTo(600.0);
    }

    @Test
    @DisplayName("Lazy leftJoin + sinkParquet enriches detail rows with group totals in streaming fashion")
    void lazyLeftJoinAndSinkParquet() {
        CupOfTea input = new CupOfTea(Schema.of("id", Integer.class, "grp", String.class, "val", Double.class));
        for (int i = 1; i <= 120; i++) {
            input.addRow(Map.of("id", i, "grp", i % 2 == 0 ? "EVEN" : "ODD", "val", 10.0));
        }

        File detailFile = tempDir.resolve("detail.parquet").toFile();
        File enrichedFile = tempDir.resolve("enriched.parquet").toFile();
        input.write().parquet(detailFile);

        CupOfTea totals = CupOfTea.scan()
                .batchSize(40)
                .parquet(detailFile)
                .groupBy("grp")
                .agg(Aggregation.SUM.of("val"))
                .collect();

        CupOfTea.scan()
                .batchSize(40)
                .parquet(detailFile)
                .leftJoin(totals, "grp")
                .sinkParquet(enrichedFile);

        CupOfTea enriched = CupOfTea.read().parquet(enrichedFile);
        assertThat(enriched.size()).isEqualTo(120);
        assertThat(enriched.getHeaders()).extracting(c -> c.columnName())
                .containsExactly("id", "grp", "val", "valSum");
        assertThat(((Number) enriched.getRow(0).get("valSum")).doubleValue()).isEqualTo(600.0);
    }

    @Test
    @DisplayName("Streaming Parquet sink writes valid empty Parquet file when 0 rows match")
    void emptyResultSinkWithSchema() {
        CupOfTea input = new CupOfTea(Schema.of("id", Integer.class, "name", String.class));
        input.addRow(Map.of("id", 1, "name", "alpha"));

        File inFile = tempDir.resolve("in_empty.parquet").toFile();
        File outFile = tempDir.resolve("out_empty.parquet").toFile();
        input.write().parquet(inFile);

        CupOfTea.scan()
                .parquet(inFile)
                .filter("id", v -> ((Number) v).intValue() > 999)
                .sinkParquet(outFile);

        assertThat(outFile).exists();
        CupOfTea readBack = CupOfTea.read().parquet(outFile);
        assertThat(readBack.size()).isEqualTo(0);
        assertThat(readBack.getHeaders()).extracting(c -> c.columnName()).containsExactly("id", "name");
    }
}
