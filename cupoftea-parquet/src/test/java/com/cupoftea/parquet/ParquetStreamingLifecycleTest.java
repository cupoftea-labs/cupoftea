package com.cupoftea.parquet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.io.OutputFile;
import org.apache.parquet.io.PositionOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ExportException;
import com.cupoftea.exceptions.SchemaMismatchException;
import com.cupoftea.exceptions.StreamingWriteException;
import com.cupoftea.spi.BatchSink;
import com.cupoftea.spi.ProgressListener;
import com.cupoftea.spi.WriteOptions;
import com.cupoftea.spi.WriteProgress;
import com.cupoftea.table.Schema;

class ParquetStreamingLifecycleTest {

    @TempDir
    Path tempDir;

    private CupOfTea createSampleFrame(int startId, int count) {
        CupOfTea df = new CupOfTea(Schema.of("id", Integer.class, "label", String.class, "val", Double.class));
        for (int i = 0; i < count; i++) {
            int id = startId + i;
            df.addRow(Map.of("id", id, "label", "row-" + id, "val", id * 1.5));
        }
        return df;
    }

    @Test
    @DisplayName("Progress listener receives per-batch and final snapshots during multi-batch sinkTo")
    void progressListenerInvokedPerBatchAndOnFinishDuringSinkTo() {
        File inFile = tempDir.resolve("input.parquet").toFile();
        File outFile = tempDir.resolve("output.parquet").toFile();
        createSampleFrame(1, 300).write().parquet(inFile);

        List<WriteProgress> events = new ArrayList<>();
        ParquetWriteConfiguration conf = ParquetWriteConfiguration.builder()
                .compression(ParquetWriteConfiguration.Compression.ZSTD)
                .build();

        CupOfTea.scan()
                .batchSize(75)
                .parquet(inFile)
                .sinkTo(new ParquetStreamingWriter(),
                        WriteOptions.builder()
                                .file(outFile)
                                .option("configuration", conf)
                                .option("progress", (ProgressListener) events::add)
                                .build());

        assertThat(events).hasSize(5); // 4 batches + 1 finalization
        assertThat(events.subList(0, 4))
                .extracting(WriteProgress::rowsWritten)
                .containsExactly(75L, 150L, 225L, 300L);
        assertThat(events.subList(0, 4))
                .extracting(WriteProgress::batchesWritten)
                .containsExactly(1L, 2L, 3L, 4L);
        assertThat(events.subList(0, 4))
                .allSatisfy(p -> assertThat(p.finished()).isFalse());

        WriteProgress last = events.get(events.size() - 1);
        assertThat(last.finished()).isTrue();
        assertThat(last.rowsWritten()).isEqualTo(300L);
        assertThat(last.batchesWritten()).isEqualTo(4L);
        assertThat(last.bytesEstimate()).isEqualTo(outFile.length());
        assertThat(CupOfTea.read().parquet(outFile).size()).isEqualTo(300);
    }

    @Test
    @DisplayName("Progress listener respects progressIntervalBatches option and always emits final snapshot")
    void progressIntervalBatchesReducesIntermediateCallbacks() {
        File inFile = tempDir.resolve("interval_in.parquet").toFile();
        File outFile = tempDir.resolve("interval_out.parquet").toFile();
        createSampleFrame(1, 250).write().parquet(inFile);

        List<WriteProgress> events = new ArrayList<>();
        CupOfTea.scan()
                .batchSize(50)
                .parquet(inFile)
                .write()
                .option("progress", (ProgressListener) events::add)
                .option("progressIntervalBatches", 2)
                .parquet(outFile);

        assertThat(events).hasSize(3); // batches 2, 4, and final
        assertThat(events).extracting(WriteProgress::batchesWritten).containsExactly(2L, 4L, 5L);
        assertThat(events).extracting(WriteProgress::rowsWritten).containsExactly(100L, 200L, 250L);
        assertThat(events.get(2).finished()).isTrue();
    }

    @Test
    @DisplayName("Failure mid-write deletes incomplete file by default and close() is idempotent")
    void failureMidWriteDeletesPartialFileAndCloseIsIdempotent() throws IOException {
        File outFile = tempDir.resolve("failed_default.parquet").toFile();
        ParquetStreamingWriter writer = new ParquetStreamingWriter();
        BatchSink sink = writer.open(WriteOptions.builder().file(outFile).build());

        sink.writeBatch(createSampleFrame(1, 50));
        assertThat(outFile).exists();

        CupOfTea mismatchedBatch = new CupOfTea(Schema.of("id", Integer.class, "other_col", String.class));
        mismatchedBatch.addRow(Map.of("id", 51, "other_col", "oops"));

        assertThatThrownBy(() -> sink.writeBatch(mismatchedBatch))
                .isInstanceOf(RuntimeException.class);

        // Partial file must be deleted by default
        assertThat(outFile).doesNotExist();

        // close() after failure must be idempotent
        sink.close();
        sink.close();
        assertThat(outFile).doesNotExist();
    }

    @Test
    @DisplayName("keepPartialOnFailure=true retains incomplete file without closing it as valid Parquet")
    void keepPartialOnFailureRetainsTruncatedFileWithoutValidFooter() throws IOException {
        File outFile = tempDir.resolve("failed_keep_partial.parquet").toFile();
        ParquetStreamingWriter writer = new ParquetStreamingWriter();
        BatchSink sink = writer.open(WriteOptions.builder()
                .file(outFile)
                .option("keepPartialOnFailure", true)
                .build());

        sink.writeBatch(createSampleFrame(1, 50));

        CupOfTea mismatchedBatch = new CupOfTea(Schema.of("id", Integer.class, "other_col", String.class));
        mismatchedBatch.addRow(Map.of("id", 51, "other_col", "oops"));

        assertThatThrownBy(() -> sink.writeBatch(mismatchedBatch))
                .isInstanceOf(RuntimeException.class);
        sink.close();

        assertThat(outFile).exists();
        assertThat(outFile.length()).isGreaterThan(0L);
        // Must NOT have a valid Parquet footer (was not closed as success)
        assertThatThrownBy(() -> ParquetFileReader.open(new NioChannelInputFile(outFile)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("is not a Parquet file");
    }

    @Test
    @DisplayName("I/O failure during streaming write throws StreamingWriteException with rowsCommitted")
    void ioFailureThrowsStreamingWriteExceptionWithCommittedCounts() throws IOException {
        OutputFile failingAfterBytes = new OutputFile() {
            @Override
            public PositionOutputStream create(long blockSizeHint) {
                return createOrOverwrite(blockSizeHint);
            }

            @Override
            public PositionOutputStream createOrOverwrite(long blockSizeHint) {
                return new PositionOutputStream() {
                    private long pos = 0;

                    @Override
                    public long getPos() {
                        return pos;
                    }

                    @Override
                    public void write(int b) throws IOException {
                        if (pos > 256) {
                            throw new IOException("Simulated disk full");
                        }
                        pos++;
                    }

                    @Override
                    public void write(byte[] b, int off, int len) throws IOException {
                        if (pos + len > 256) {
                            throw new IOException("Simulated disk full");
                        }
                        pos += len;
                    }
                };
            }

            @Override
            public boolean supportsBlockSize() {
                return false;
            }

            @Override
            public long defaultBlockSize() {
                return 0;
            }
        };

        ParquetColumnarBatchConsumer consumer = ParquetColumnarBatchConsumer.open(
                failingAfterBytes, ParquetWriteConfiguration.defaults());
        BatchSink sink = consumer.asBatchSink();

        // Batch 1 is buffered in ParquetFileWriter or small enough; write multiple batches until failure
        CupOfTea batch = createSampleFrame(1, 500);
        assertThatThrownBy(() -> {
            sink.writeBatch(batch);
            sink.finish();
        }).isInstanceOf(StreamingWriteException.class)
                .satisfies(ex -> {
                    StreamingWriteException swe = (StreamingWriteException) ex;
                    assertThat(swe.getRowsCommitted()).isGreaterThanOrEqualTo(0L);
                    assertThat(swe.getPartIndex()).isEqualTo(-1);
                });

        sink.close(); // idempotent
    }

    @Test
    @DisplayName("sinkTo cleans up partial output file when pipeline fails mid-stream")
    void sinkToDeletesPartialOutputOnMidStreamFailure() {
        File inFile = tempDir.resolve("sinkto_fail_in.parquet").toFile();
        File outFile = tempDir.resolve("sinkto_fail_out.parquet").toFile();
        createSampleFrame(1, 200).write().parquet(inFile);

        AtomicInteger batchCount = new AtomicInteger();
        ProgressListener failingOnSecondBatch = p -> {
            if (batchCount.incrementAndGet() == 2) {
                throw new IllegalStateException("Simulated downstream abort");
            }
        };

        assertThatThrownBy(() -> CupOfTea.scan()
                .batchSize(50)
                .parquet(inFile)
                .sinkTo(new ParquetStreamingWriter(),
                        WriteOptions.builder()
                                .file(outFile)
                                .progress(failingOnSecondBatch)
                                .build()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Simulated downstream abort");

        assertThat(outFile).doesNotExist();
    }

    @Test
    @DisplayName("Parquet concat reports file/row progress and cleans up partial output on failure")
    void concatProgressAndFailureCleanup() throws IOException {
        Path part1 = tempDir.resolve("part1.parquet");
        Path part2 = tempDir.resolve("part2.parquet");
        Path badPart = tempDir.resolve("bad_part.parquet");

        createSampleFrame(1, 40).write().parquet(part1.toFile());
        createSampleFrame(41, 60).write().parquet(part2.toFile());
        Files.writeString(badPart, "not a parquet file");

        Path goodOut = tempDir.resolve("concat_ok.parquet");
        List<WriteProgress> events = new ArrayList<>();
        CupOfTea.parquet()
                .concat(part1, part2)
                .option("progress", (ProgressListener) events::add)
                .write(goodOut);

        assertThat(events).hasSize(3); // 2 parts + 1 final
        assertThat(events).extracting(WriteProgress::filesWritten).containsExactly(1, 2, 2);
        assertThat(events).extracting(WriteProgress::rowsWritten).containsExactly(40L, 100L, 100L);
        assertThat(events.get(2).finished()).isTrue();

        Path failOut = tempDir.resolve("concat_fail.parquet");
        assertThatThrownBy(() -> CupOfTea.parquet()
                .concat(part1, badPart)
                .write(failOut))
                .isInstanceOf(ExportException.class)
                .satisfies(ex -> {
                    assertThat(ex.getCause()).isInstanceOf(StreamingWriteException.class);
                    StreamingWriteException swe = (StreamingWriteException) ex.getCause();
                    assertThat(swe.getRowsCommitted()).isEqualTo(40L);
                    assertThat(swe.getPartIndex()).isEqualTo(1);
                });

        assertThat(failOut).doesNotExist();

        // Also verify SchemaMismatchException deletes partial output by default
        Path mismatchPart = tempDir.resolve("mismatch.parquet");
        CupOfTea wrongSchema = new CupOfTea(Schema.of("id", Integer.class, "label", String.class));
        wrongSchema.addRow(Map.of("id", 1, "label", "x"));
        wrongSchema.write().parquet(mismatchPart.toFile());

        Path mismatchOut = tempDir.resolve("concat_mismatch.parquet");
        assertThatThrownBy(() -> CupOfTea.parquet()
                .concat(part1, mismatchPart)
                .write(mismatchOut))
                .isInstanceOf(SchemaMismatchException.class);
        assertThat(mismatchOut).doesNotExist();
    }
}
