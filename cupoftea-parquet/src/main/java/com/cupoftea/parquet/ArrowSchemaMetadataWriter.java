package com.cupoftea.parquet;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

import com.cupoftea.table.Column;

/**
 * Serializes a CupOfTea schema into a Base64-encoded Apache Arrow IPC Schema message
 * suitable for the {@code ARROW:schema} Parquet footer metadata key.
 * <p>
 * Implemented without a runtime dependency on {@code arrow-vector} so that
 * {@code cupoftea-parquet} remains lightweight and requires no extra JVM module opens.
 */
public final class ArrowSchemaMetadataWriter {

    public static final String ARROW_SCHEMA_KEY = "ARROW:schema";

    // Arrow Flatbuffers constants (from org.apache.arrow.flatbuf)
    private static final short METADATA_VERSION_V5 = 4;
    private static final byte MESSAGE_HEADER_SCHEMA = 1;
    private static final short ENDIANNESS_LITTLE = 0;

    private static final byte TYPE_INT = 2;
    private static final byte TYPE_FLOATING_POINT = 3;
    private static final byte TYPE_UTF8 = 5;
    private static final byte TYPE_BOOL = 6;
    private static final byte TYPE_DECIMAL = 7;
    private static final byte TYPE_DATE = 8;
    private static final byte TYPE_TIMESTAMP = 10;
    private static final byte TYPE_LARGE_UTF8 = 20;

    private static final short PRECISION_SINGLE = 1;
    private static final short PRECISION_DOUBLE = 2;

    private static final short DATE_UNIT_DAY = 0;
    private static final short DATE_UNIT_MILLISECOND = 1;

    private static final short TIME_UNIT_MICROSECOND = 2;

    private ArrowSchemaMetadataWriter() {
    }

    /**
     * Encodes the given columns and decimal scales into the Base64 {@code ARROW:schema} value.
     */
    public static String encodeArrowSchema(
            List<Column> columns,
            Map<String, int[]> decimalPrecisionScale,
            boolean stringAsLargeUtf8) {
        byte[] ipcBytes = serializeArrowSchemaMessage(columns, decimalPrecisionScale, stringAsLargeUtf8);
        return Base64.getEncoder().encodeToString(ipcBytes);
    }

    static byte[] serializeArrowSchemaMessage(
            List<Column> columns,
            Map<String, int[]> decimalPrecisionScale,
            boolean stringAsLargeUtf8) {
        MiniFlatBufferBuilder fb = new MiniFlatBufferBuilder(1024);

        int[] fieldOffsets = new int[columns.size()];
        for (int i = 0; i < columns.size(); i++) {
            Column col = columns.get(i);
            fieldOffsets[i] = buildField(fb, col, decimalPrecisionScale, stringAsLargeUtf8);
        }

        int fieldsVec = fb.createOffsetVector(fieldOffsets);

        // Schema table: slots: 0=endianness(short), 1=fields(vec), 2=custom_metadata, 3=features
        fb.startTable(4);
        fb.addShort(0, ENDIANNESS_LITTLE, (short) 0);
        fb.addOffset(1, fieldsVec);
        int schemaOffset = fb.endTable();

        // Message table: slots: 0=version(short), 1=header_type(byte), 2=header(table), 3=bodyLength(long), 4=custom_metadata
        fb.startTable(5);
        fb.addShort(0, METADATA_VERSION_V5, (short) 0);
        fb.addByte(1, MESSAGE_HEADER_SCHEMA, (byte) 0);
        fb.addOffset(2, schemaOffset);
        fb.addLong(3, 0L, 0L);
        int messageOffset = fb.endTable();

        byte[] flatbuf = fb.finish(messageOffset);
        int paddedLen = (flatbuf.length + 7) & ~7;
        ByteBuffer out = ByteBuffer.allocate(8 + paddedLen).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(-1); // 0xFFFFFFFF IPC continuation marker
        out.putInt(paddedLen);
        out.put(flatbuf);
        // remaining bytes are zero-padded
        return out.array();
    }

    private static int buildField(
            MiniFlatBufferBuilder fb,
            Column col,
            Map<String, int[]> decimalPrecisionScale,
            boolean stringAsLargeUtf8) {
        int nameOffset = fb.createString(col.columnName());
        int childrenVec = fb.createOffsetVector(new int[0]);

        Class<?> type = col.columnType();
        byte arrowTypeTag;
        int arrowTypeOffset;

        if (type == Integer.class || type == int.class) {
            arrowTypeTag = TYPE_INT;
            arrowTypeOffset = buildInt(fb, 32, true);
        } else if (type == Long.class || type == long.class) {
            arrowTypeTag = TYPE_INT;
            arrowTypeOffset = buildInt(fb, 64, true);
        } else if (type == Short.class || type == short.class) {
            arrowTypeTag = TYPE_INT;
            arrowTypeOffset = buildInt(fb, 16, true);
        } else if (type == Byte.class || type == byte.class) {
            arrowTypeTag = TYPE_INT;
            arrowTypeOffset = buildInt(fb, 8, true);
        } else if (type == Float.class || type == float.class) {
            arrowTypeTag = TYPE_FLOATING_POINT;
            arrowTypeOffset = buildFloatingPoint(fb, PRECISION_SINGLE);
        } else if (type == Double.class || type == double.class) {
            arrowTypeTag = TYPE_FLOATING_POINT;
            arrowTypeOffset = buildFloatingPoint(fb, PRECISION_DOUBLE);
        } else if (type == Boolean.class || type == boolean.class) {
            arrowTypeTag = TYPE_BOOL;
            arrowTypeOffset = buildEmptyTable(fb);
        } else if (type == LocalDate.class) {
            arrowTypeTag = TYPE_DATE;
            arrowTypeOffset = buildDate(fb, DATE_UNIT_DAY);
        } else if (type == Date.class) {
            arrowTypeTag = TYPE_DATE;
            arrowTypeOffset = buildDate(fb, DATE_UNIT_MILLISECOND);
        } else if (type == LocalDateTime.class) {
            arrowTypeTag = TYPE_TIMESTAMP;
            arrowTypeOffset = buildTimestamp(fb, TIME_UNIT_MICROSECOND, null);
        } else if (type == Instant.class) {
            arrowTypeTag = TYPE_TIMESTAMP;
            arrowTypeOffset = buildTimestamp(fb, TIME_UNIT_MICROSECOND, "UTC");
        } else if (type == BigDecimal.class) {
            int[] ps = decimalPrecisionScale != null ? decimalPrecisionScale.get(col.columnName()) : null;
            int precision = ps != null ? ps[0] : 38;
            int scale = ps != null ? ps[1] : 10;
            arrowTypeTag = TYPE_DECIMAL;
            arrowTypeOffset = buildDecimal(fb, precision, scale, 128);
        } else if (stringAsLargeUtf8) {
            arrowTypeTag = TYPE_LARGE_UTF8;
            arrowTypeOffset = buildEmptyTable(fb);
        } else {
            arrowTypeTag = TYPE_UTF8;
            arrowTypeOffset = buildEmptyTable(fb);
        }

        // Field table: 0=name, 1=nullable, 2=type_type, 3=type, 4=dictionary, 5=children, 6=custom_metadata
        fb.startTable(7);
        fb.addOffset(0, nameOffset);
        fb.addBoolean(1, col.nullable(), false);
        fb.addByte(2, arrowTypeTag, (byte) 0);
        fb.addOffset(3, arrowTypeOffset);
        fb.addOffset(5, childrenVec);
        return fb.endTable();
    }

    private static int buildEmptyTable(MiniFlatBufferBuilder fb) {
        fb.startTable(0);
        return fb.endTable();
    }

    private static int buildInt(MiniFlatBufferBuilder fb, int bitWidth, boolean isSigned) {
        fb.startTable(2);
        fb.addInt(0, bitWidth, 0);
        fb.addBoolean(1, isSigned, false);
        return fb.endTable();
    }

    private static int buildFloatingPoint(MiniFlatBufferBuilder fb, short precision) {
        fb.startTable(1);
        fb.addShort(0, precision, (short) 0);
        return fb.endTable();
    }

    private static int buildDate(MiniFlatBufferBuilder fb, short unit) {
        fb.startTable(1);
        fb.addShort(0, unit, (short) 1); // Date.unit defaults to MILLISECOND(1) in Schema.fbs!
        return fb.endTable();
    }

    private static int buildTimestamp(MiniFlatBufferBuilder fb, short unit, String timezone) {
        int tzOffset = timezone != null ? fb.createString(timezone) : 0;
        fb.startTable(2);
        fb.addShort(0, unit, (short) 0);
        if (tzOffset != 0) {
            fb.addOffset(1, tzOffset);
        }
        return fb.endTable();
    }

    private static int buildDecimal(MiniFlatBufferBuilder fb, int precision, int scale, int bitWidth) {
        fb.startTable(3);
        fb.addInt(0, precision, 0);
        fb.addInt(1, scale, 0);
        fb.addInt(2, bitWidth, 128);
        return fb.endTable();
    }

    /**
     * Minimal, self-contained Flatbuffers encoder (little-endian, backward-growing buffer).
     */
    private static final class MiniFlatBufferBuilder {
        private byte[] buf;
        private int space;
        private int minAlign = 1;
        private int[] vtable;
        private int vtableSize;
        private int objectStart;

        MiniFlatBufferBuilder(int initialCapacity) {
            this.buf = new byte[initialCapacity];
            this.space = initialCapacity;
        }

        private int offset() {
            return buf.length - space;
        }

        private void prep(int size, int additionalBytes) {
            if (size > minAlign) {
                minAlign = size;
            }
            int alignSize = ((~(buf.length - space + additionalBytes)) + 1) & (size - 1);
            while (space < alignSize + size + additionalBytes) {
                int oldLen = buf.length;
                int newLen = oldLen * 2;
                byte[] grown = new byte[newLen];
                System.arraycopy(buf, 0, grown, newLen - oldLen, oldLen);
                buf = grown;
                space += newLen - oldLen;
            }
            if (alignSize > 0) {
                space -= alignSize;
                Arrays.fill(buf, space, space + alignSize, (byte) 0);
            }
        }

        private void putByte(byte x) {
            buf[--space] = x;
        }

        private void putShort(short x) {
            space -= 2;
            buf[space] = (byte) x;
            buf[space + 1] = (byte) (x >>> 8);
        }

        private void putInt(int x) {
            space -= 4;
            buf[space] = (byte) x;
            buf[space + 1] = (byte) (x >>> 8);
            buf[space + 2] = (byte) (x >>> 16);
            buf[space + 3] = (byte) (x >>> 24);
        }

        private void putLong(long x) {
            space -= 8;
            for (int i = 0; i < 8; i++) {
                buf[space + i] = (byte) (x >>> (i * 8));
            }
        }

        private void putRelativeOffset(int targetOffset) {
            prep(4, 0);
            int rel = offset() - targetOffset + 4;
            putInt(rel);
        }

        int createString(String s) {
            byte[] utf8 = s.getBytes(StandardCharsets.UTF_8);
            prep(4, utf8.length + 1);
            putByte((byte) 0);
            space -= utf8.length;
            System.arraycopy(utf8, 0, buf, space, utf8.length);
            prep(4, 0);
            putInt(utf8.length);
            return offset();
        }

        int createOffsetVector(int[] offsets) {
            prep(4, offsets.length * 4);
            for (int i = offsets.length - 1; i >= 0; i--) {
                putRelativeOffset(offsets[i]);
            }
            prep(4, 0);
            putInt(offsets.length);
            return offset();
        }

        void startTable(int numFields) {
            if (vtable == null || vtable.length < numFields) {
                vtable = new int[numFields];
            }
            vtableSize = numFields;
            Arrays.fill(vtable, 0, numFields, 0);
            objectStart = offset();
        }

        void addBoolean(int slot, boolean x, boolean defaultVal) {
            if (x != defaultVal) {
                prep(1, 0);
                putByte(x ? (byte) 1 : (byte) 0);
                vtable[slot] = offset();
            }
        }

        void addByte(int slot, byte x, byte defaultVal) {
            if (x != defaultVal) {
                prep(1, 0);
                putByte(x);
                vtable[slot] = offset();
            }
        }

        void addShort(int slot, short x, short defaultVal) {
            if (x != defaultVal) {
                prep(2, 0);
                putShort(x);
                vtable[slot] = offset();
            }
        }

        void addInt(int slot, int x, int defaultVal) {
            if (x != defaultVal) {
                prep(4, 0);
                putInt(x);
                vtable[slot] = offset();
            }
        }

        void addLong(int slot, long x, long defaultVal) {
            if (x != defaultVal) {
                prep(8, 0);
                putLong(x);
                vtable[slot] = offset();
            }
        }

        void addOffset(int slot, int off) {
            if (off != 0) {
                putRelativeOffset(off);
                vtable[slot] = offset();
            }
        }

        int endTable() {
            prep(4, 0);
            putInt(0); // placeholder for vtable soffset
            int tablePos = offset();
            int tableByteSize = tablePos - objectStart;

            int vtableByteSize = 4 + vtableSize * 2;
            prep(2, vtableByteSize);
            for (int i = vtableSize - 1; i >= 0; i--) {
                int fieldOffset = vtable[i] != 0 ? (tablePos - vtable[i]) : 0;
                putShort((short) fieldOffset);
            }
            putShort((short) tableByteSize);
            putShort((short) vtableByteSize);
            int vtablePos = offset();

            // Patch vtable soffset at tablePos (buffer index = buf.length - tablePos)
            int soffset = vtablePos - tablePos;
            int idx = buf.length - tablePos;
            buf[idx] = (byte) soffset;
            buf[idx + 1] = (byte) (soffset >>> 8);
            buf[idx + 2] = (byte) (soffset >>> 16);
            buf[idx + 3] = (byte) (soffset >>> 24);

            return tablePos;
        }

        byte[] finish(int rootTable) {
            prep(minAlign, 4);
            putRelativeOffset(rootTable);
            return Arrays.copyOfRange(buf, space, buf.length);
        }
    }
}
