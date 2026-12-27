package com.cupoftea.importers;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.apache.parquet.bytes.DirectByteBufferAllocator;
import org.apache.parquet.column.ColumnDescriptor;
import org.apache.parquet.column.ColumnReader;
import org.apache.parquet.column.impl.ColumnReaderImpl;
import org.apache.parquet.column.page.PageReadStore;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.ParquetReadOptions;
import org.apache.parquet.io.api.PrimitiveConverter;
import org.apache.parquet.schema.LogicalTypeAnnotation;
import org.apache.parquet.schema.MessageType;
import org.apache.parquet.schema.OriginalType;
import org.apache.parquet.schema.PrimitiveType;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ImportException;
import com.cupoftea.utils.ErrorSanitizer;
import com.cupoftea.importers.interfaces.IParquetImporter;
import com.cupoftea.parquet.NioChannelInputFile;
import com.cupoftea.table.DataFrame;
import com.cupoftea.table.vector.BooleanColumnVector;
import com.cupoftea.table.vector.ColumnVector;
import com.cupoftea.table.vector.DoubleColumnVector;
import com.cupoftea.table.vector.FloatColumnVector;
import com.cupoftea.table.vector.IntColumnVector;
import com.cupoftea.table.vector.LongColumnVector;
import com.cupoftea.table.vector.ObjectColumnVector;
import com.cupoftea.table.vector.StringColumnVector;

public class ParquetImporter implements IParquetImporter {

    private static final PrimitiveConverter DUMMY_CONVERTER = new PrimitiveConverter() {};

    private final CupOfTea dataFrame;

    public ParquetImporter(final CupOfTea dataFrame) {
        this.dataFrame = dataFrame;
    }

    /**
     * Dumps data from a Parquet file into the CupOfTea data frame using columnar vectorized reading.
     * 
     * @param file Parquet file.
     */
    @Override
    public void importFromParquet(final File file) {
        if (file == null) {
            throw new ImportException("File cannot be null");
        }
        if (!file.exists()) {
            throw new ImportException("File does not exist: " + file.getPath());
        }

        importFromInputFile(new NioChannelInputFile(file), file.getPath());
    }

    public void importFromUri(final java.net.URI uri) {
        if (uri == null) {
            throw new ImportException("URI cannot be null");
        }
        importFromInputFile(new NioChannelInputFile(uri), ErrorSanitizer.sanitizeUri(uri));
    }

    public void importFromInputFile(final org.apache.parquet.io.InputFile inputFile, final String locationDescription) {
        ParquetReadOptions options = ParquetReadOptions.builder()
                .withAllocator(DirectByteBufferAllocator.getInstance())
                .useOffHeapDecryptBuffer(true)
                .build();
        try (ParquetFileReader reader = ParquetFileReader.open(inputFile, options)) {
            MessageType schema = reader.getFileMetaData().getSchema();
            int initialCapacity = resolveInitialCapacity(reader.getRecordCount());
            List<ColumnDescriptor> descriptors = schema.getColumns();
            List<ColumnVector> vectors = new ArrayList<>(descriptors.size());

            for (ColumnDescriptor cd : descriptors) {
                String colName = cd.getPath()[0];
                vectors.add(createColumnVector(colName, cd, initialCapacity));
            }

            PageReadStore rowGroup;
            while ((rowGroup = reader.readNextRowGroup()) != null) {
                int rgRows = (int) rowGroup.getRowCount();
                for (int colIdx = 0; colIdx < descriptors.size(); colIdx++) {
                    ColumnDescriptor cd = descriptors.get(colIdx);
                    ColumnVector vec = vectors.get(colIdx);
                    ColumnReader cr = new ColumnReaderImpl(cd, rowGroup.getPageReader(cd), DUMMY_CONVERTER, null);
                    int maxDl = cd.getMaxDefinitionLevel();

                    for (int r = 0; r < rgRows; r++) {
                        if (cr.getCurrentDefinitionLevel() < maxDl) {
                            vec.appendNull();
                        } else {
                            readColumnValue(cd, cr, vec);
                        }
                        cr.consume();
                    }
                }
            }

            DataFrame loaded = DataFrame.fromVectors(vectors);
            if (this.dataFrame != null) {
                this.dataFrame.setDataFrame(loaded);
            }
        } catch (IOException e) {
            throw new ImportException("Failed to read Parquet data: " + locationDescription, e);
        } catch (Exception e) {
            if (e instanceof ImportException) {
                throw (ImportException) e;
            }
            throw new ImportException("Failed to read Parquet data: " + locationDescription, e);
        }
    }

    static final int MAX_INITIAL_VECTOR_CAPACITY = 1_000_000;

    static int resolveInitialCapacity(long recordCount) {
        if (recordCount < 0) {
            throw new ImportException("Invalid negative record count in Parquet metadata: " + recordCount);
        }
        return (int) Math.min(recordCount, MAX_INITIAL_VECTOR_CAPACITY);
    }

    public static Class<?> resolveColumnClass(ColumnDescriptor cd) {
        PrimitiveType pt = cd.getPrimitiveType();
        LogicalTypeAnnotation lta = pt.getLogicalTypeAnnotation();
        if (lta instanceof LogicalTypeAnnotation.DateLogicalTypeAnnotation) {
            return java.time.LocalDate.class;
        }
        if (lta instanceof LogicalTypeAnnotation.TimestampLogicalTypeAnnotation ts) {
            return ts.isAdjustedToUTC() ? Instant.class : LocalDateTime.class;
        }
        if (lta instanceof LogicalTypeAnnotation.DecimalLogicalTypeAnnotation) {
            return java.math.BigDecimal.class;
        }

        OriginalType ot = pt.getOriginalType();
        if (ot != null) {
            switch (ot) {
                case UTF8, JSON, BSON, ENUM -> { return String.class; }
                case DATE -> { return java.time.LocalDate.class; }
                case TIME_MILLIS, TIME_MICROS, TIMESTAMP_MILLIS, TIMESTAMP_MICROS -> { return java.time.Instant.class; }
                case DECIMAL -> { return java.math.BigDecimal.class; }
                default -> {}
            }
        }

        switch (cd.getType()) {
            case INT32 -> { return Integer.class; }
            case INT64 -> { return Long.class; }
            case FLOAT -> { return Float.class; }
            case DOUBLE -> { return Double.class; }
            case BOOLEAN -> { return Boolean.class; }
            case BINARY -> { return String.class; }
            default -> { return String.class; }
        }
    }

    public static ColumnVector createColumnVector(String colName, ColumnDescriptor cd, int initialCapacity) {
        Class<?> logicalClass = resolveColumnClass(cd);
        if (logicalClass == LocalDate.class || logicalClass == LocalDateTime.class
                || logicalClass == Instant.class || logicalClass == BigDecimal.class) {
            return new ObjectColumnVector(colName, logicalClass, initialCapacity, true);
        }
        switch (cd.getType()) {
            case INT32 -> { return new IntColumnVector(colName, initialCapacity, true); }
            case INT64 -> { return new LongColumnVector(colName, initialCapacity, true); }
            case FLOAT -> { return new FloatColumnVector(colName, initialCapacity, true); }
            case DOUBLE -> { return new DoubleColumnVector(colName, initialCapacity, true); }
            case BOOLEAN -> { return new BooleanColumnVector(colName, initialCapacity, true); }
            case BINARY -> { return new StringColumnVector(colName, initialCapacity, true); }
            default -> { return new StringColumnVector(colName, initialCapacity, true); }
        }
    }

    public static void readColumnValue(ColumnDescriptor cd, ColumnReader cr, ColumnVector vec) {
        PrimitiveType pt = cd.getPrimitiveType();
        LogicalTypeAnnotation lta = pt.getLogicalTypeAnnotation();

        if (lta instanceof LogicalTypeAnnotation.DateLogicalTypeAnnotation
                || pt.getOriginalType() == OriginalType.DATE) {
            ((ObjectColumnVector) vec).appendObject(LocalDate.ofEpochDay(cr.getInteger()));
            return;
        }
        if (lta instanceof LogicalTypeAnnotation.TimestampLogicalTypeAnnotation ts) {
            long raw = cr.getLong();
            Instant inst = switch (ts.getUnit()) {
                case MILLIS -> Instant.ofEpochMilli(raw);
                case MICROS -> Instant.ofEpochSecond(Math.floorDiv(raw, 1_000_000L), Math.floorMod(raw, 1_000_000L) * 1_000L);
                case NANOS -> Instant.ofEpochSecond(Math.floorDiv(raw, 1_000_000_000L), Math.floorMod(raw, 1_000_000_000L));
            };
            Object value = ts.isAdjustedToUTC() ? inst : LocalDateTime.ofInstant(inst, ZoneOffset.UTC);
            ((ObjectColumnVector) vec).appendObject(value);
            return;
        }
        if (pt.getOriginalType() == OriginalType.TIMESTAMP_MILLIS) {
            ((ObjectColumnVector) vec).appendObject(Instant.ofEpochMilli(cr.getLong()));
            return;
        }
        if (pt.getOriginalType() == OriginalType.TIMESTAMP_MICROS) {
            long raw = cr.getLong();
            Instant inst = Instant.ofEpochSecond(Math.floorDiv(raw, 1_000_000L), Math.floorMod(raw, 1_000_000L) * 1_000L);
            ((ObjectColumnVector) vec).appendObject(inst);
            return;
        }
        if (lta instanceof LogicalTypeAnnotation.DecimalLogicalTypeAnnotation dec) {
            int scale = dec.getScale();
            BigDecimal bd = switch (cd.getType()) {
                case INT32 -> BigDecimal.valueOf(cr.getInteger(), scale);
                case INT64 -> BigDecimal.valueOf(cr.getLong(), scale);
                default -> new BigDecimal(new BigInteger(cr.getBinary().getBytes()), scale);
            };
            ((ObjectColumnVector) vec).appendObject(bd);
            return;
        }

        switch (cd.getType()) {
            case INT32 -> ((IntColumnVector) vec).appendInt(cr.getInteger());
            case INT64 -> ((LongColumnVector) vec).appendLong(cr.getLong());
            case FLOAT -> ((FloatColumnVector) vec).appendFloat(cr.getFloat());
            case DOUBLE -> ((DoubleColumnVector) vec).appendDouble(cr.getDouble());
            case BOOLEAN -> ((BooleanColumnVector) vec).appendBoolean(cr.getBoolean());
            case BINARY -> {
                byte[] bytes = cr.getBinary().getBytes();
                ((StringColumnVector) vec).appendUtf8Bytes(bytes, 0, bytes.length);
            }
            default -> {
                byte[] bytes = cr.getBinary().getBytes();
                ((StringColumnVector) vec).appendUtf8Bytes(bytes, 0, bytes.length);
            }
        }
    }
}
