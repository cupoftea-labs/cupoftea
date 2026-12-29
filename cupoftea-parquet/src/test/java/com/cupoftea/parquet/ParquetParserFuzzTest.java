package com.cupoftea.parquet;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import org.apache.parquet.io.InputFile;
import org.apache.parquet.io.SeekableInputStream;
import org.junit.jupiter.api.Test;

import com.code_intelligence.jazzer.junit.FuzzTest;
import com.cupoftea.CupOfTea;
import com.cupoftea.importers.ParquetImporter;

/**
 * Jazzer fuzz tests for {@link ParquetImporter} using an in-memory {@link InputFile}
 * (runs in fast regression mode during normal {@code mvn verify}; set {@code JAZZER_FUZZ=1}
 * for coverage-guided fuzzing).
 */
class ParquetParserFuzzTest {

    @FuzzTest(maxDuration = "20s")
    void fuzzParquetImporter(byte[] data) {
        CupOfTea df = new CupOfTea();
        ParquetImporter importer = new ParquetImporter(df);
        try {
            importer.importFromInputFile(new ByteArrayInputFile(data), "fuzz.parquet");
        } catch (IllegalArgumentException expected) {
            // Expected on invalid, truncated, or corrupt Parquet files (includes ImportException)
        }
    }

    @Test
    void regressionSeeds() {
        byte[][] seeds = {
                new byte[0],
                "PAR1".getBytes(StandardCharsets.US_ASCII),
                "PAR1\0\0\0\0PAR1".getBytes(StandardCharsets.US_ASCII),
                "NOT_A_PARQUET_FILE_AT_ALL_1234567890".getBytes(StandardCharsets.US_ASCII)
        };
        for (byte[] seed : seeds) {
            fuzzParquetImporter(seed);
        }
    }

    /**
     * Zero-disk-I/O {@link InputFile} implementation backed by a {@code byte[]} for high-throughput fuzzing.
     */
    private static final class ByteArrayInputFile implements InputFile {
        private final byte[] bytes;

        ByteArrayInputFile(byte[] bytes) {
            this.bytes = bytes != null ? bytes : new byte[0];
        }

        @Override
        public long getLength() {
            return bytes.length;
        }

        @Override
        public SeekableInputStream newStream() {
            return new ByteArraySeekableInputStream(bytes);
        }
    }

    private static final class ByteArraySeekableInputStream extends SeekableInputStream {
        private final byte[] bytes;
        private int pos;

        ByteArraySeekableInputStream(byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public long getPos() {
            return pos;
        }

        @Override
        public void seek(long newPos) throws IOException {
            if (newPos < 0 || newPos > bytes.length) {
                throw new IOException("Seek out of bounds: " + newPos);
            }
            this.pos = (int) newPos;
        }

        @Override
        public int read() {
            if (pos >= bytes.length) {
                return -1;
            }
            return bytes[pos++] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (len == 0) {
                return 0;
            }
            if (pos >= bytes.length) {
                return -1;
            }
            int toRead = Math.min(len, bytes.length - pos);
            System.arraycopy(bytes, pos, b, off, toRead);
            pos += toRead;
            return toRead;
        }

        @Override
        public void readFully(byte[] b) throws IOException {
            readFully(b, 0, b.length);
        }

        @Override
        public void readFully(byte[] b, int start, int len) throws IOException {
            int n = read(b, start, len);
            if (n < len) {
                throw new EOFException("Unexpected EOF while reading " + len + " bytes");
            }
        }

        @Override
        public int read(ByteBuffer buf) {
            if (!buf.hasRemaining()) {
                return 0;
            }
            if (pos >= bytes.length) {
                return -1;
            }
            int toRead = Math.min(buf.remaining(), bytes.length - pos);
            buf.put(bytes, pos, toRead);
            pos += toRead;
            return toRead;
        }

        @Override
        public void readFully(ByteBuffer buf) throws IOException {
            while (buf.hasRemaining()) {
                int n = read(buf);
                if (n < 0) {
                    throw new EOFException("Unexpected EOF while filling ByteBuffer");
                }
            }
        }
    }
}
