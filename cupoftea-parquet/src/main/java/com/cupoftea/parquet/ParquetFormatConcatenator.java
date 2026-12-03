package com.cupoftea.parquet;

import java.io.File;
import java.io.IOException;
import java.util.List;

import com.cupoftea.exceptions.ExportException;
import com.cupoftea.exceptions.SchemaMismatchException;
import com.cupoftea.exceptions.StreamingWriteException;
import com.cupoftea.spi.FormatConcatenator;
import com.cupoftea.spi.ProgressListener;
import com.cupoftea.spi.WriteOptions;
import com.cupoftea.spi.WriteProgress;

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

        ProgressListener listener = options != null ? options.getProgressListener() : null;
        int interval = options != null ? options.getProgressIntervalBatches() : 1;
        boolean keepPartial = options != null && options.isKeepPartialOnFailure();

        ParquetAppender appender = ParquetAppender.open(target);
        int currentPartIndex = 0;
        try {
            for (int i = 0; i < parts.size(); i++) {
                currentPartIndex = i;
                appender.appendParquetFile(parts.get(i));
                if (listener != null && (i + 1) % interval == 0) {
                    long bytes = target.exists() ? target.length() : -1L;
                    listener.onProgress(new WriteProgress(
                            appender.getTotalRowsAppended(), i + 1L, bytes, i + 1, false));
                }
            }
            appender.close();
            if (listener != null) {
                long bytes = target.exists() ? target.length() : -1L;
                listener.onProgress(new WriteProgress(
                        appender.getTotalRowsAppended(), parts.size(), bytes, parts.size(), true));
            }
        } catch (SchemaMismatchException e) {
            appender.abort(keepPartial);
            throw e;
        } catch (ExportException e) {
            long rowsCommitted = appender.getTotalRowsAppended();
            appender.abort(keepPartial);
            if (e.getCause() instanceof IOException ioEx) {
                StreamingWriteException swe = new StreamingWriteException(
                        e.getMessage(), ioEx, rowsCommitted, currentPartIndex, currentPartIndex);
                throw new ExportException(e.getMessage(), swe);
            }
            throw e;
        } catch (RuntimeException t) {
            long rowsCommitted = appender.getTotalRowsAppended();
            appender.abort(keepPartial);
            StreamingWriteException swe = new StreamingWriteException(
                    "Parquet concatenation failed at part " + currentPartIndex + " after " + rowsCommitted + " rows: " + t.getMessage(),
                    t,
                    rowsCommitted,
                    currentPartIndex,
                    currentPartIndex);
            throw new ExportException(swe.getMessage(), swe);
        } catch (Error e) {
            appender.abort(keepPartial);
            throw e;
        }
    }
}
