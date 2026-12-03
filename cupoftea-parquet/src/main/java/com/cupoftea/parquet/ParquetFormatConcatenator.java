package com.cupoftea.parquet;

import java.io.File;
import java.util.List;

import com.cupoftea.exceptions.ExportException;
import com.cupoftea.spi.FormatConcatenator;
import com.cupoftea.spi.WriteOptions;

/**
 * {@link FormatConcatenator} provider for concatenating Parquet files with identical schemas
 * at the row-group / column-chunk level without full in-memory materialization.
 */
public class ParquetFormatConcatenator implements FormatConcatenator {

    @Override
    public String format() {
        return "parquet";
    }

    @Override
    public void concat(List<File> parts, File target, WriteOptions options) {
        if (parts == null || parts.isEmpty()) {
            throw new ExportException("At least one input Parquet file must be provided for concatenation");
        }
        if (target == null) {
            throw new ExportException("Target output file cannot be null");
        }

        try (ParquetAppender appender = ParquetAppender.open(target)) {
            for (File part : parts) {
                appender.appendParquetFile(part);
            }
        }
    }
}
