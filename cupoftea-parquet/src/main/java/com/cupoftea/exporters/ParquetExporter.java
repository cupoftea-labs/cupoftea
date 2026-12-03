package com.cupoftea.exporters;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;

import org.apache.hadoop.conf.Configuration;
import org.apache.parquet.column.ColumnDescriptor;
import org.apache.parquet.column.ColumnWriteStore;
import org.apache.parquet.column.ColumnWriter;
import org.apache.parquet.column.ParquetProperties;
import org.apache.parquet.hadoop.CodecFactory;
import org.apache.parquet.hadoop.ColumnChunkPageWriteStore;
import org.apache.parquet.hadoop.ParquetFileWriter;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.hadoop.codec.ZstandardCodec;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.LocalOutputFile;
import org.apache.parquet.io.api.Binary;
import org.apache.parquet.schema.LogicalTypeAnnotation;
import org.apache.parquet.schema.MessageType;
import org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName;
import org.apache.parquet.schema.Type;
import org.apache.parquet.schema.Types;
import org.jetbrains.annotations.ApiStatus;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ExportException;
import com.cupoftea.exporters.interfaces.IParquetExporter;
import com.cupoftea.parquet.ArrowSchemaMetadataWriter;
import com.cupoftea.parquet.ParquetWriteConfiguration;
import com.cupoftea.table.Column;
import com.cupoftea.table.Schema;
import com.cupoftea.table.interfaces.IDataFrame;
import com.cupoftea.table.vector.BooleanColumnVector;
import com.cupoftea.table.vector.ColumnVector;
import com.cupoftea.table.vector.DictionaryColumnVector;
import com.cupoftea.table.vector.DoubleColumnVector;
import com.cupoftea.table.vector.FloatColumnVector;
import com.cupoftea.table.vector.IntColumnVector;
import com.cupoftea.table.vector.LongColumnVector;
import com.cupoftea.table.vector.ParallelVectorEngine;
import com.cupoftea.table.vector.StringColumnVector;

/**
 * High-performance Parquet exporter that consumes primitive and object ColumnVectors directly
 * without Avro or Hadoop GenericRecord row-by-row object allocations,
 * and parallelizes row group encoding across available cores.
 */
public class ParquetExporter implements IParquetExporter {

    private static final int PARALLEL_ROW_THRESHOLD = 16_384;
    private static final int MIN_CHUNK_ROW_SIZE = 16_384;
    private static final int DEFAULT_DECIMAL_SCALE = 10;

    private final CupOfTea dataFrame;

    public ParquetExporter(CupOfTea dataFrame) {
        this.dataFrame = dataFrame;
    }

    /**
     * Create a PARQUET file from the data frame using default configuration.
     *
     * @param file path to your PARQUET file. Can't be null.
     */
    @Override
    public void exportToParquet(File file) {
        exportToParquet(file, ParquetWriteConfiguration.defaults());
    }

    /**
     * Create a PARQUET file from the data frame using the given {@link ParquetWriteConfiguration}.
     *
     * @param file          path to your PARQUET file. Can't be null.
     * @param configuration Parquet write configuration (compression, writer version, Arrow schema, etc.).
     */
    @Override
    public void exportToParquet(File file, ParquetWriteConfiguration configuration) {
        if (file == null) {
            throw new ExportException("File cannot be null");
        }
        ParquetWriteConfiguration config = configuration != null
                ? configuration
                : ParquetWriteConfiguration.defaults();

        try {
            IDataFrame df = this.dataFrame.getDataFrame();
            int rowCount = df.size();
            List<Column> headers = resolveEffectiveHeaders(df, config);
            List<ColumnVector> vectors = resolveVectors(df, headers);
            Map<String, int[]> decimalPrecisionScale = resolveDecimalPrecisionScale(headers, vectors, config);

            MessageType schema = buildParquetSchemaFromVectors(headers, vectors, decimalPrecisionScale);

            ParquetProperties props = buildParquetProperties(config);
            Configuration hadoopConf = buildHadoopConfiguration(config);
            CompressionCodecName codecName = config.getCompression().toParquetCodec();

            ParquetFileWriter fileWriter = new ParquetFileWriter(
                    new LocalOutputFile(file.toPath()),
                    schema,
                    ParquetFileWriter.Mode.CREATE,
                    config.getRowGroupSize(),
                    ParquetWriter.MAX_PADDING_SIZE_DEFAULT,
                    null,
                    props
            );
            fileWriter.start();

            ExecutorService executor = df.getExecutor();
            if (executor == null) {
                executor = ForkJoinPool.commonPool();
            }

            int parallelism = ParallelVectorEngine.getParallelism(executor);
            if (rowCount >= PARALLEL_ROW_THRESHOLD && parallelism > 1) {
                exportParallelRowGroups(headers, vectors, schema, props, hadoopConf, codecName,
                        decimalPrecisionScale, rowCount, fileWriter, executor, parallelism);
            } else {
                writeRowGroup(headers, vectors, 0, rowCount, schema, props, hadoopConf, codecName,
                        decimalPrecisionScale, fileWriter);
            }

            Map<String, String> footerMetadata = buildFooterMetadata(headers, decimalPrecisionScale, config);

            fileWriter.end(footerMetadata);
            fileWriter.close();

        } catch (IOException e) {
            throw new ExportException("Failed to export to Parquet file: " + file.getPath(), e);
        } catch (Exception e) {
            if (e instanceof ExportException) {
                throw (ExportException) e;
            }
            throw new ExportException("Failed to export to Parquet file: " + file.getPath(), e);
        }
    }

    /**
     * Builds a Parquet {@link MessageType} from CupOfTea {@link Column} definitions.
     */
    public static MessageType buildParquetSchema(List<Column> headers) {
        return buildParquetSchemaFromVectors(headers, null, Collections.emptyMap());
    }

    /**
     * Builds a Parquet {@link MessageType} from CupOfTea {@link Column} definitions.
     */
    public static MessageType buildParquetSchema(
            List<Column> headers,
            IDataFrame df,
            Map<String, int[]> decimalPrecisionScale) {
        return buildParquetSchemaFromVectors(headers, resolveVectors(df, headers), decimalPrecisionScale);
    }

    /**
     * Builds a Parquet {@link MessageType} from CupOfTea {@link Column} definitions and {@link ColumnVector}s.
     */
    @ApiStatus.Experimental
    public static MessageType buildParquetSchemaFromVectors(
            List<Column> headers,
            List<ColumnVector> vectors,
            Map<String, int[]> decimalPrecisionScale) {
        Types.MessageTypeBuilder builder = Types.buildMessage();
        for (int i = 0; i < headers.size(); i++) {
            Column col = headers.get(i);
            ColumnVector vec = (vectors != null && i < vectors.size()) ? vectors.get(i) : null;
            Type.Repetition repetition = (!col.nullable() && (vec == null || vec.getNullCount() == 0))
                    ? Type.Repetition.REQUIRED
                    : Type.Repetition.OPTIONAL;
            Class<?> columnType = col.columnType();

            if (columnType == Integer.class || columnType == int.class) {
                builder.primitive(PrimitiveTypeName.INT32, repetition).named(col.columnName());
            } else if (columnType == Short.class || columnType == short.class) {
                builder.primitive(PrimitiveTypeName.INT32, repetition)
                        .as(LogicalTypeAnnotation.intType(16, true))
                        .named(col.columnName());
            } else if (columnType == Byte.class || columnType == byte.class) {
                builder.primitive(PrimitiveTypeName.INT32, repetition)
                        .as(LogicalTypeAnnotation.intType(8, true))
                        .named(col.columnName());
            } else if (columnType == Long.class || columnType == long.class) {
                builder.primitive(PrimitiveTypeName.INT64, repetition).named(col.columnName());
            } else if (columnType == Double.class || columnType == double.class) {
                builder.primitive(PrimitiveTypeName.DOUBLE, repetition).named(col.columnName());
            } else if (columnType == Float.class || columnType == float.class) {
                builder.primitive(PrimitiveTypeName.FLOAT, repetition).named(col.columnName());
            } else if (columnType == Boolean.class || columnType == boolean.class) {
                builder.primitive(PrimitiveTypeName.BOOLEAN, repetition).named(col.columnName());
            } else if (columnType == LocalDate.class) {
                builder.primitive(PrimitiveTypeName.INT32, repetition)
                        .as(LogicalTypeAnnotation.dateType())
                        .named(col.columnName());
            } else if (columnType == LocalDateTime.class) {
                builder.primitive(PrimitiveTypeName.INT64, repetition)
                        .as(LogicalTypeAnnotation.timestampType(false, LogicalTypeAnnotation.TimeUnit.MICROS))
                        .named(col.columnName());
            } else if (columnType == Instant.class || columnType == Date.class) {
                builder.primitive(PrimitiveTypeName.INT64, repetition)
                        .as(LogicalTypeAnnotation.timestampType(true, LogicalTypeAnnotation.TimeUnit.MICROS))
                        .named(col.columnName());
            } else if (columnType == BigDecimal.class) {
                int[] ps = decimalPrecisionScale != null ? decimalPrecisionScale.get(col.columnName()) : null;
                int precision = ps != null ? ps[0] : 38;
                int scale = ps != null ? ps[1] : DEFAULT_DECIMAL_SCALE;
                builder.primitive(PrimitiveTypeName.FIXED_LEN_BYTE_ARRAY, repetition)
                        .length(16)
                        .as(LogicalTypeAnnotation.decimalType(scale, precision))
                        .named(col.columnName());
            } else {
                builder.primitive(PrimitiveTypeName.BINARY, repetition)
                        .as(LogicalTypeAnnotation.stringType())
                        .named(col.columnName());
            }
        }
        return builder.named("DataFrame");
    }

    public static List<Column> resolveEffectiveHeaders(IDataFrame df, ParquetWriteConfiguration config) {
        if (config != null && config.getSchema() != null && !config.getSchema().isEmpty()) {
            List<Column> configured = config.getSchema().getColumns();
            if (df != null) {
                for (Column col : configured) {
                    if (df.getColumnVector(col.columnName()) == null) {
                        throw new ExportException("Column in configured schema not found in DataFrame: " + col.columnName());
                    }
                }
            }
            return configured;
        }
        return df != null ? df.getHeaders() : Collections.emptyList();
    }

    /**
     * Resolves the {@link ColumnVector}s matching {@code headers} in order.
     */
    public static List<ColumnVector> resolveVectors(IDataFrame df, List<Column> headers) {
        if (df == null || headers == null || headers.isEmpty()) {
            return Collections.emptyList();
        }
        List<ColumnVector> vectors = new ArrayList<>(headers.size());
        for (Column col : headers) {
            vectors.add(df.getColumnVector(col.columnName()));
        }
        return vectors;
    }

    /**
     * Resolves the effective headers for a columnar batch, honoring {@link ParquetWriteConfiguration#getSchema()} if set.
     */
    @ApiStatus.Experimental
    public static List<Column> resolveEffectiveHeaders(Schema schema, ParquetWriteConfiguration config) {
        if (config != null && config.getSchema() != null && !config.getSchema().isEmpty()) {
            List<Column> configured = config.getSchema().getColumns();
            if (schema != null && !schema.isEmpty()) {
                for (Column col : configured) {
                    if (schema.indexOf(col.columnName()) < 0) {
                        throw new ExportException("Column in configured schema not found in batch Schema: " + col.columnName());
                    }
                }
            }
            return configured;
        }
        return schema != null ? schema.getColumns() : Collections.emptyList();
    }

    /**
     * Aligns {@code columns} from {@code sourceSchema} to match {@code targetHeaders} order.
     */
    @ApiStatus.Experimental
    public static List<ColumnVector> alignVectors(Schema sourceSchema, List<ColumnVector> columns, List<Column> targetHeaders) {
        if (targetHeaders == null || targetHeaders.isEmpty()) {
            return Collections.emptyList();
        }
        if (columns == null) {
            return Collections.nCopies(targetHeaders.size(), null);
        }
        if (sourceSchema == null || sourceSchema.getColumns().equals(targetHeaders)) {
            if (columns.size() >= targetHeaders.size()) {
                return columns.subList(0, targetHeaders.size());
            }
        }
        List<ColumnVector> aligned = new ArrayList<>(targetHeaders.size());
        for (Column target : targetHeaders) {
            int idx = sourceSchema != null ? sourceSchema.indexOf(target.columnName()) : -1;
            if (idx >= 0 && idx < columns.size()) {
                aligned.add(columns.get(idx));
            } else {
                ColumnVector found = null;
                for (ColumnVector vec : columns) {
                    if (vec != null && target.columnName().equals(vec.getName())) {
                        found = vec;
                        break;
                    }
                }
                if (found == null) {
                    throw new ExportException("Column in configured schema not found in columnar batch: " + target.columnName());
                }
                aligned.add(found);
            }
        }
        return aligned;
    }

    public static Map<String, int[]> resolveDecimalPrecisionScale(
            IDataFrame df, List<Column> headers, ParquetWriteConfiguration config) {
        return resolveDecimalPrecisionScale(headers, resolveVectors(df, headers), config);
    }

    @ApiStatus.Experimental
    public static Map<String, int[]> resolveDecimalPrecisionScale(
            List<Column> headers, List<ColumnVector> vectors, ParquetWriteConfiguration config) {
        Map<String, int[]> result = new LinkedHashMap<>();
        ParquetWriteConfiguration effectiveConfig = config != null ? config : ParquetWriteConfiguration.defaults();
        for (int i = 0; i < headers.size(); i++) {
            Column col = headers.get(i);
            if (col.columnType() == BigDecimal.class) {
                int precision = effectiveConfig.getDecimalPrecision();
                int scale = effectiveConfig.getDecimalScale();
                if (scale < 0) {
                    ColumnVector vec = (vectors != null && i < vectors.size()) ? vectors.get(i) : null;
                    scale = inferMaxDecimalScale(vec, DEFAULT_DECIMAL_SCALE);
                }
                result.put(col.columnName(), new int[]{precision, scale});
            }
        }
        return result;
    }

    public static ParquetProperties buildParquetProperties(ParquetWriteConfiguration config) {
        ParquetWriteConfiguration effectiveConfig = config != null ? config : ParquetWriteConfiguration.defaults();
        return ParquetProperties.builder()
                .withWriterVersion(effectiveConfig.getWriterVersion().toParquetWriterVersion())
                .withDictionaryEncoding(effectiveConfig.isDictionaryEncoding())
                .withPageSize(effectiveConfig.getPageSize())
                .withDictionaryPageSize(effectiveConfig.getDictionaryPageSize())
                .build();
    }

    public static Map<String, String> buildFooterMetadata(
            List<Column> headers,
            Map<String, int[]> decimalPrecisionScale,
            ParquetWriteConfiguration config) {
        ParquetWriteConfiguration effectiveConfig = config != null ? config : ParquetWriteConfiguration.defaults();
        Map<String, String> footerMetadata = new LinkedHashMap<>();
        if (effectiveConfig.isEmitArrowSchema() && headers != null && !headers.isEmpty()) {
            footerMetadata.put(
                    ArrowSchemaMetadataWriter.ARROW_SCHEMA_KEY,
                    ArrowSchemaMetadataWriter.encodeArrowSchema(
                            headers,
                            decimalPrecisionScale != null ? decimalPrecisionScale : Collections.emptyMap(),
                            effectiveConfig.isStringAsLargeUtf8()
                    )
            );
        }
        footerMetadata.putAll(effectiveConfig.getExtraMetadata());
        return footerMetadata;
    }

    private static int inferMaxDecimalScale(ColumnVector vec, int fallbackScale) {
        if (vec == null) {
            return fallbackScale;
        }
        int maxScale = -1;
        int size = vec.size();
        for (int i = 0; i < size; i++) {
            if (!vec.isNull(i)) {
                Object val = vec.getObject(i);
                if (val instanceof BigDecimal bd) {
                    maxScale = Math.max(maxScale, Math.max(0, bd.scale()));
                }
            }
        }
        return maxScale >= 0 ? Math.min(maxScale, 18) : fallbackScale;
    }

    public static Configuration buildHadoopConfiguration(ParquetWriteConfiguration config) {
        Configuration hadoopConf = new Configuration();
        if (config != null
                && config.getCompression() == ParquetWriteConfiguration.Compression.ZSTD
                && config.getCompressionLevel() != null) {
            hadoopConf.setInt(ZstandardCodec.PARQUET_COMPRESS_ZSTD_LEVEL, config.getCompressionLevel());
        }
        return hadoopConf;
    }

    private static class EncodedRowGroup {
        final ColumnChunkPageWriteStore pageStore;
        final ColumnWriteStore columnStore;
        final CodecFactory codecFactory;
        final int startRow;
        final int endRow;

        EncodedRowGroup(ColumnChunkPageWriteStore pageStore, ColumnWriteStore columnStore, CodecFactory codecFactory, int startRow, int endRow) {
            this.pageStore = pageStore;
            this.columnStore = columnStore;
            this.codecFactory = codecFactory;
            this.startRow = startRow;
            this.endRow = endRow;
        }

        void close() {
            try {
                columnStore.close();
                pageStore.close();
                codecFactory.release();
            } catch (Exception ignored) {
            }
        }
    }

    private void exportParallelRowGroups(List<Column> headers, List<ColumnVector> vectors, MessageType schema,
                                         ParquetProperties props, Configuration hadoopConf,
                                         CompressionCodecName codecName,
                                         Map<String, int[]> decimalPrecisionScale,
                                         int rowCount, ParquetFileWriter fileWriter,
                                         ExecutorService executor, int parallelism) throws IOException {
        int chunkSize = Math.max(MIN_CHUNK_ROW_SIZE, (rowCount + parallelism - 1) / parallelism);
        int numChunks = (rowCount + chunkSize - 1) / chunkSize;
        List<Callable<EncodedRowGroup>> tasks = new ArrayList<>(numChunks);

        for (int i = 0; i < numChunks; i++) {
            final int start = i * chunkSize;
            final int end = Math.min(rowCount, (i + 1) * chunkSize);
            if (start >= end) continue;

            tasks.add(new Callable<EncodedRowGroup>() {
                @Override
                public EncodedRowGroup call() throws IOException {
                    return encodeRowGroup(headers, vectors, schema, props, hadoopConf, codecName,
                            decimalPrecisionScale, start, end);
                }
            });
        }

        try {
            List<Future<EncodedRowGroup>> futures = executor.invokeAll(tasks);
            for (Future<EncodedRowGroup> future : futures) {
                EncodedRowGroup rg = future.get();
                try {
                    int count = rg.endRow - rg.startRow;
                    fileWriter.startBlock(count);
                    rg.pageStore.flushToFileWriter(fileWriter);
                    fileWriter.endBlock();
                } finally {
                    rg.close();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Parquet row group encoding interrupted", e);
        } catch (Exception e) {
            throw new IOException("Failed to encode Parquet row groups in parallel", e);
        }
    }

    private static EncodedRowGroup encodeRowGroup(List<Column> headers, List<ColumnVector> vectors, MessageType schema,
                                           ParquetProperties props, Configuration hadoopConf,
                                           CompressionCodecName codecName,
                                           Map<String, int[]> decimalPrecisionScale,
                                           int start, int end) {
        CodecFactory codecFactory = new CodecFactory(hadoopConf, props.getPageSizeThreshold());
        CodecFactory.BytesCompressor compressor = codecFactory.getCompressor(codecName);

        ColumnChunkPageWriteStore pageStore = new ColumnChunkPageWriteStore(
                compressor,
                schema,
                props.getAllocator(),
                props.getColumnIndexTruncateLength(),
                props.getPageWriteChecksumEnabled()
        );

        ColumnWriteStore columnStore = props.newColumnWriteStore(schema, pageStore);
        int count = end - start;

        for (int colIdx = 0; colIdx < headers.size(); colIdx++) {
            Column col = headers.get(colIdx);
            ColumnDescriptor cd = schema.getColumns().get(colIdx);
            ColumnWriter cw = columnStore.getColumnWriter(cd);
            ColumnVector vec = (vectors != null && colIdx < vectors.size()) ? vectors.get(colIdx) : null;
            int maxDl = cd.getMaxDefinitionLevel();
            Class<?> targetType = col.columnType();

            if (targetType == LocalDate.class) {
                writeDateColumn(cw, vec, start, end, maxDl);
            } else if (targetType == LocalDateTime.class) {
                writeTimestampColumn(cw, vec, start, end, maxDl, false);
            } else if (targetType == Instant.class || targetType == Date.class) {
                writeTimestampColumn(cw, vec, start, end, maxDl, true);
            } else if (targetType == BigDecimal.class) {
                int[] ps = decimalPrecisionScale.get(col.columnName());
                int scale = ps != null ? ps[1] : DEFAULT_DECIMAL_SCALE;
                writeDecimalColumn(cw, vec, start, end, maxDl, scale);
            } else if (vec instanceof IntColumnVector iv) {
                int[] data = iv.getRawData();
                for (int r = start; r < end; r++) {
                    if (iv.isNull(r)) {
                        cw.writeNull(0, 0);
                    } else {
                        cw.write(data[r], 0, maxDl);
                    }
                }
            } else if (vec instanceof LongColumnVector lv) {
                long[] data = lv.getRawData();
                for (int r = start; r < end; r++) {
                    if (lv.isNull(r)) {
                        cw.writeNull(0, 0);
                    } else {
                        cw.write(data[r], 0, maxDl);
                    }
                }
            } else if (vec instanceof DoubleColumnVector dv) {
                double[] data = dv.getRawData();
                for (int r = start; r < end; r++) {
                    if (dv.isNull(r)) {
                        cw.writeNull(0, 0);
                    } else {
                        cw.write(data[r], 0, maxDl);
                    }
                }
            } else if (vec instanceof FloatColumnVector fv) {
                float[] data = fv.getRawData();
                for (int r = start; r < end; r++) {
                    if (fv.isNull(r)) {
                        cw.writeNull(0, 0);
                    } else {
                        cw.write(data[r], 0, maxDl);
                    }
                }
            } else if (vec instanceof BooleanColumnVector bv) {
                for (int r = start; r < end; r++) {
                    if (bv.isNull(r)) {
                        cw.writeNull(0, 0);
                    } else {
                        cw.write(bv.getBoolean(r), 0, maxDl);
                    }
                }
            } else if (vec instanceof DictionaryColumnVector dcv) {
                int dictSize = dcv.getDictionarySize();
                Binary[] dictBinaries = new Binary[dictSize];
                String[] rawDict = dcv.getDictionary();
                for (int d = 0; d < dictSize; d++) {
                    String s = rawDict[d];
                    dictBinaries[d] = s != null ? Binary.fromString(s) : null;
                }
                for (int r = start; r < end; r++) {
                    if (dcv.isNull(r)) {
                        cw.writeNull(0, 0);
                    } else {
                        int code = dcv.getCodeUnchecked(r);
                        Binary bin = dictBinaries[code];
                        if (bin != null) {
                            cw.write(bin, 0, maxDl);
                        } else {
                            cw.writeNull(0, 0);
                        }
                    }
                }
            } else if (vec instanceof StringColumnVector sv) {
                byte[] rawBytes = sv.getValues();
                int[] offsets = sv.getOffsets();
                for (int r = start; r < end; r++) {
                    if (sv.isNull(r)) {
                        cw.writeNull(0, 0);
                    } else {
                        int s = offsets[r];
                        int len = offsets[r + 1] - s;
                        cw.write(Binary.fromByteArray(rawBytes, s, len), 0, maxDl);
                    }
                }
            } else {
                writeGenericColumn(cw, vec, targetType, start, end, maxDl);
            }
        }

        for (int r = 0; r < count; r++) {
            columnStore.endRecord();
        }
        columnStore.flush();

        return new EncodedRowGroup(pageStore, columnStore, codecFactory, start, end);
    }

    private static void writeDateColumn(ColumnWriter cw, ColumnVector vec, int start, int end, int maxDl) {
        for (int r = start; r < end; r++) {
            if (vec == null || vec.isNull(r)) {
                cw.writeNull(0, 0);
                continue;
            }
            Object val = vec.getObject(r);
            if (val == null) {
                cw.writeNull(0, 0);
            } else if (val instanceof LocalDate ld) {
                cw.write((int) ld.toEpochDay(), 0, maxDl);
            } else if (val instanceof java.sql.Date sd) {
                cw.write((int) sd.toLocalDate().toEpochDay(), 0, maxDl);
            } else if (val instanceof Date d) {
                cw.write((int) d.toInstant().atZone(ZoneOffset.UTC).toLocalDate().toEpochDay(), 0, maxDl);
            } else if (val instanceof Number n) {
                cw.write(n.intValue(), 0, maxDl);
            } else {
                cw.write((int) LocalDate.parse(val.toString()).toEpochDay(), 0, maxDl);
            }
        }
    }

    private static void writeTimestampColumn(ColumnWriter cw, ColumnVector vec, int start, int end, int maxDl, boolean utc) {
        for (int r = start; r < end; r++) {
            if (vec == null || vec.isNull(r)) {
                cw.writeNull(0, 0);
                continue;
            }
            Object val = vec.getObject(r);
            if (val == null) {
                cw.writeNull(0, 0);
            } else if (val instanceof LocalDateTime ldt) {
                long micros = ldt.toEpochSecond(ZoneOffset.UTC) * 1_000_000L + (ldt.getNano() / 1_000L);
                cw.write(micros, 0, maxDl);
            } else if (val instanceof Instant inst) {
                long micros = inst.getEpochSecond() * 1_000_000L + (inst.getNano() / 1_000L);
                cw.write(micros, 0, maxDl);
            } else if (val instanceof java.sql.Timestamp ts) {
                Instant inst = utc ? ts.toInstant() : ts.toLocalDateTime().toInstant(ZoneOffset.UTC);
                long micros = inst.getEpochSecond() * 1_000_000L + (inst.getNano() / 1_000L);
                cw.write(micros, 0, maxDl);
            } else if (val instanceof Date d) {
                long micros = d.getTime() * 1_000L;
                cw.write(micros, 0, maxDl);
            } else if (val instanceof Number n) {
                cw.write(n.longValue(), 0, maxDl);
            } else {
                Instant inst = utc ? Instant.parse(val.toString()) : LocalDateTime.parse(val.toString()).toInstant(ZoneOffset.UTC);
                long micros = inst.getEpochSecond() * 1_000_000L + (inst.getNano() / 1_000L);
                cw.write(micros, 0, maxDl);
            }
        }
    }

    private static void writeDecimalColumn(ColumnWriter cw, ColumnVector vec, int start, int end, int maxDl, int scale) {
        for (int r = start; r < end; r++) {
            if (vec == null || vec.isNull(r)) {
                cw.writeNull(0, 0);
                continue;
            }
            Object val = vec.getObject(r);
            if (val == null) {
                cw.writeNull(0, 0);
            } else {
                BigDecimal bd = (val instanceof BigDecimal) ? (BigDecimal) val : new BigDecimal(val.toString());
                BigDecimal scaled = bd.scale() == scale ? bd : bd.setScale(scale, RoundingMode.HALF_UP);
                byte[] unscaled = scaled.unscaledValue().toByteArray();
                byte[] buf = new byte[16];
                byte pad = scaled.signum() < 0 ? (byte) 0xFF : (byte) 0x00;
                Arrays.fill(buf, pad);
                int len = Math.min(unscaled.length, 16);
                System.arraycopy(unscaled, unscaled.length - len, buf, 16 - len, len);
                cw.write(Binary.fromConstantByteArray(buf), 0, maxDl);
            }
        }
    }

    private static void writeGenericColumn(ColumnWriter cw, ColumnVector vec, Class<?> targetType, int start, int end, int maxDl) {
        for (int r = start; r < end; r++) {
            Object val = vec != null ? vec.getObject(r) : null;
            if (val == null) {
                cw.writeNull(0, 0);
            } else if (targetType == Integer.class || targetType == int.class
                    || targetType == Short.class || targetType == short.class
                    || targetType == Byte.class || targetType == byte.class) {
                cw.write(((Number) val).intValue(), 0, maxDl);
            } else if (targetType == Long.class || targetType == long.class) {
                cw.write(((Number) val).longValue(), 0, maxDl);
            } else if (targetType == Double.class || targetType == double.class) {
                cw.write(((Number) val).doubleValue(), 0, maxDl);
            } else if (targetType == Float.class || targetType == float.class) {
                cw.write(((Number) val).floatValue(), 0, maxDl);
            } else if (targetType == Boolean.class || targetType == boolean.class) {
                cw.write((Boolean) val, 0, maxDl);
            } else {
                cw.write(Binary.fromString(val.toString()), 0, maxDl);
            }
        }
    }

    public static void exportSingleRowGroup(IDataFrame df, List<Column> headers, MessageType schema,
                                            ParquetProperties props, int start, int end,
                                            ParquetFileWriter fileWriter) throws IOException {
        exportSingleRowGroup(df, headers, schema, props, new Configuration(),
                CompressionCodecName.SNAPPY, Collections.emptyMap(), start, end, fileWriter);
    }

    public static void exportSingleRowGroup(IDataFrame df, List<Column> headers, MessageType schema,
                                      ParquetProperties props, Configuration hadoopConf,
                                      CompressionCodecName codecName,
                                      Map<String, int[]> decimalPrecisionScale,
                                      int start, int end,
                                      ParquetFileWriter fileWriter) throws IOException {
        writeRowGroup(headers, resolveVectors(df, headers), start, end, schema, props,
                hadoopConf, codecName, decimalPrecisionScale, fileWriter);
    }

    /**
     * Encodes a slice {@code [start, end)} of {@link ColumnVector}s directly into Parquet column pages
     * and flushes the resulting row group to {@code fileWriter} without row materialization.
     */
    @ApiStatus.Experimental
    public static void writeRowGroup(List<Column> headers, List<ColumnVector> vectors,
                                     int start, int end,
                                     MessageType schema,
                                     ParquetProperties props, Configuration hadoopConf,
                                     CompressionCodecName codecName,
                                     Map<String, int[]> decimalPrecisionScale,
                                     ParquetFileWriter fileWriter) throws IOException {
        if (start >= end) {
            return;
        }
        EncodedRowGroup rg = encodeRowGroup(headers, vectors, schema, props, hadoopConf, codecName,
                decimalPrecisionScale, start, end);
        try {
            int count = end - start;
            fileWriter.startBlock(count);
            rg.pageStore.flushToFileWriter(fileWriter);
            fileWriter.endBlock();
        } finally {
            rg.close();
        }
    }

    /**
     * Convenience overload for custom sinks that manage their own {@link ParquetFileWriter}
     * and want to reuse CupOfTea's vector-to-page-store encoder with {@link ParquetWriteConfiguration}.
     */
    @ApiStatus.Experimental
    public static void writeRowGroup(Schema schema, List<ColumnVector> columns,
                                     int rowCount,
                                     MessageType parquetSchema,
                                     ParquetWriteConfiguration config,
                                     ParquetFileWriter fileWriter) throws IOException {
        if (rowCount <= 0) {
            return;
        }
        ParquetWriteConfiguration effectiveConfig = config != null ? config : ParquetWriteConfiguration.defaults();
        List<Column> headers = resolveEffectiveHeaders(schema, effectiveConfig);
        List<ColumnVector> aligned = alignVectors(schema, columns, headers);
        Map<String, int[]> decimalPrecisionScale = resolveDecimalPrecisionScale(headers, aligned, effectiveConfig);
        writeRowGroup(
                headers,
                aligned,
                0,
                rowCount,
                parquetSchema,
                buildParquetProperties(effectiveConfig),
                buildHadoopConfiguration(effectiveConfig),
                effectiveConfig.getCompression().toParquetCodec(),
                decimalPrecisionScale,
                fileWriter
        );
    }

    /**
     * Builds a default Parquet {@link MessageType} schema from CupOfTea column headers.
     */
    public static MessageType buildSchema(List<Column> headers) {
        org.apache.parquet.schema.Types.MessageTypeBuilder builder = org.apache.parquet.schema.Types.buildMessage();
        for (Column col : headers) {
            Class<?> columnType = col.columnType();
            if (columnType == Integer.class || columnType == int.class) {
                builder.optional(org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.INT32).named(col.columnName());
            } else if (columnType == Long.class || columnType == long.class) {
                builder.optional(org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.INT64).named(col.columnName());
            } else if (columnType == Double.class || columnType == double.class) {
                builder.optional(org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.DOUBLE).named(col.columnName());
            } else if (columnType == Float.class || columnType == float.class) {
                builder.optional(org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.FLOAT).named(col.columnName());
            } else if (columnType == Boolean.class || columnType == boolean.class) {
                builder.optional(org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.BOOLEAN).named(col.columnName());
            } else {
                builder.optional(org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.BINARY)
                        .as(org.apache.parquet.schema.LogicalTypeAnnotation.stringType())
                        .named(col.columnName());
            }
        }
        return builder.named("DataFrame");
    }

    /**
     * Encodes and writes the given {@link IDataFrame} as a row group into an open {@link ParquetFileWriter}.
     */
    public static void writeRowGroups(IDataFrame df, List<Column> headers, MessageType schema,
                                      ParquetProperties props, ParquetFileWriter fileWriter) throws IOException {
        int rowCount = df.size();
        if (rowCount == 0) {
            return;
        }
        exportSingleRowGroup(df, headers, schema, props, new Configuration(),
                CompressionCodecName.SNAPPY, Collections.emptyMap(), 0, rowCount, fileWriter);
    }
}
