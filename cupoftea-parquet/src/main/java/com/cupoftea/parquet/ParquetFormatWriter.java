package com.cupoftea.parquet;

import java.io.File;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ExportException;
import com.cupoftea.exporters.ParquetExporter;
import com.cupoftea.spi.FormatWriter;
import com.cupoftea.spi.WriteOptions;
import com.cupoftea.table.Schema;
import com.cupoftea.table.interfaces.IDataFrame;

public class ParquetFormatWriter implements FormatWriter {

    @Override
    public String format() {
        return "parquet";
    }

    @Override
    public void write(IDataFrame dataFrame, WriteOptions options) {
        if (options == null) {
            throw new ExportException("WriteOptions cannot be null");
        }
        File file = options.getFile();
        if (file == null && options.getPath() != null) {
            file = new File(options.getPath());
        }
        if (file == null) {
            throw new ExportException("Target file or path must be provided");
        }

        ParquetWriteConfiguration config = null;
        Object rawConfig = options.getOption("configuration");
        if (rawConfig instanceof ParquetWriteConfiguration pwc) {
            config = pwc;
        }
        Object rawSchema = options.getOption("schema");
        if (rawSchema instanceof Schema schema) {
            if (config == null) {
                config = ParquetWriteConfiguration.builder().schema(schema).build();
            } else if (config.getSchema() == null) {
                config = ParquetWriteConfiguration.builder()
                        .compression(config.getCompression())
                        .compressionLevel(config.getCompressionLevel())
                        .writerVersion(config.getWriterVersion())
                        .dictionaryEncoding(config.isDictionaryEncoding())
                        .pageSize(config.getPageSize())
                        .dictionaryPageSize(config.getDictionaryPageSize())
                        .rowGroupSize(config.getRowGroupSize())
                        .emitArrowSchema(config.isEmitArrowSchema())
                        .stringAsLargeUtf8(config.isStringAsLargeUtf8())
                        .extraMetadata(config.getExtraMetadata())
                        .createdBy(config.getCreatedBy())
                        .decimalPrecision(config.getDecimalPrecision())
                        .schema(schema)
                        .build();
            }
        }

        CupOfTea cot = new CupOfTea(dataFrame);
        ParquetExporter exporter = new ParquetExporter(cot);
        if (config != null) {
            exporter.exportToParquet(file, config);
        } else {
            exporter.exportToParquet(file);
        }
    }
}
