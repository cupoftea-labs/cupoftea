package com.cupoftea.lazy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.function.Predicate;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.CupOfTeaException;
import com.cupoftea.exceptions.ExportException;
import com.cupoftea.utils.ErrorSanitizer;
import com.cupoftea.io.LazyDataFrameWriter;
import com.cupoftea.spi.BatchSink;
import com.cupoftea.spi.ScanOptions;
import com.cupoftea.spi.StreamingFormatWriter;
import com.cupoftea.spi.WriteOptions;
import com.cupoftea.table.Aggregate;
import com.cupoftea.table.Aggregation;
import com.cupoftea.table.Column;
import com.cupoftea.table.DataFrame;
import com.cupoftea.table.Schema;
import com.cupoftea.utils.interfaces.IFilter;

/**
 * Fluent Lazy DataFrame evaluation node.
 * Evaluates execution graphs lazily over stream chunks/partitions for out-of-core data processing.
 */
public class LazyCupOfTea implements LazyDataFrame {

    private final LazySource source;
    private final List<IFilter> filters = new ArrayList<>();
    private List<String> selectColumns = null;
    private long limit = -1;
    private LazyGroupBy groupBy = null;
    private Aggregate[] aggregates = null;
    private List<String> orderColumns = null;
    private CupOfTea joinTable = null;
    private List<String> joinLeftOn = null;
    private List<String> joinRightOn = null;

    private boolean parallel = true;
    private ExecutorService executor = null;
    private int batchSize = 65_536;
    private int chunkSizeBytes = 0;

    public LazyCupOfTea(LazySource source) {
        if (source == null) {
            throw new IllegalArgumentException("LazySource cannot be null");
        }
        this.source = source;
    }

    public LazyCupOfTea(LazySource source, ScanOptions options) {
        this(source);
        if (options != null) {
            this.parallel = options.isParallel();
            this.executor = options.getExecutor();
            if (options.getBatchSize() > 0) {
                this.batchSize = options.getBatchSize();
            }
            if (options.getChunkSizeBytes() > 0) {
                this.chunkSizeBytes = options.getChunkSizeBytes();
            }
        }
    }

    public static LazyCupOfTea fromSource(LazySource source) {
        return new LazyCupOfTea(source);
    }

    public static LazyCupOfTea fromDataFrame(CupOfTea df) {
        return new LazyCupOfTea(new InMemoryLazySource(df));
    }

    public LazySource getSource() {
        return source;
    }

    @Override
    public Schema getSchema() {
        return source.getSchema();
    }

    @Override
    public List<Column> getHeaders() {
        return source.getHeaders();
    }

    // --- Pipeline Operations ---

    @Override
    public LazyCupOfTea filter(IFilter filter) {
        if (filter != null) {
            this.filters.add(filter);
        }
        return this;
    }

    @Override
    public LazyCupOfTea filter(String column, Predicate<Object> predicate) {
        if (column == null || predicate == null) {
            throw new IllegalArgumentException("Column and predicate cannot be null");
        }
        return filter(row -> predicate.test(row.get(column)));
    }

    @Override
    public LazyCupOfTea select(String... columns) {
        if (columns == null || columns.length == 0) {
            throw new IllegalArgumentException("At least one column must be specified");
        }
        this.selectColumns = Arrays.asList(columns);
        return this;
    }

    public LazyCupOfTea select(List<String> columns) {
        if (columns == null || columns.isEmpty()) {
            throw new IllegalArgumentException("Columns list cannot be null or empty");
        }
        this.selectColumns = new ArrayList<>(columns);
        return this;
    }

    @Override
    public LazyCupOfTea drop(String... columns) {
        if (columns == null || columns.length == 0) {
            return this;
        }
        Set<String> dropSet = new HashSet<>(Arrays.asList(columns));
        List<Column> headers = getHeaders();
        List<String> remaining = new ArrayList<>();
        if (headers != null) {
            for (Column c : headers) {
                if (!dropSet.contains(c.columnName())) {
                    remaining.add(c.columnName());
                }
            }
        }
        this.selectColumns = remaining;
        return this;
    }

    @Override
    public LazyCupOfTea limit(long n) {
        if (n < 0) {
            throw new IllegalArgumentException("Limit must be non-negative");
        }
        this.limit = n;
        return this;
    }

    @Override
    public LazyGroupBy groupBy(String... columns) {
        return new LazyGroupBy(this, columns);
    }

    @Override
    public LazyCupOfTea agg(Aggregate... aggregates) {
        if (aggregates == null || aggregates.length == 0) {
            throw new IllegalArgumentException("At least one aggregate must be specified");
        }
        this.aggregates = aggregates.clone();
        return this;
    }

    @Override
    public LazyCupOfTea agg(Aggregation... aggregations) {
        if (aggregations == null || aggregations.length == 0) {
            throw new IllegalArgumentException("At least one aggregation must be specified");
        }
        List<Column> headers = getHeaders();
        String firstCol = (headers != null && !headers.isEmpty()) ? headers.get(0).columnName() : "0";
        Aggregate[] aggs = new Aggregate[aggregations.length];
        for (int i = 0; i < aggregations.length; i++) {
            aggs[i] = aggregations[i].of(firstCol);
        }
        return agg(aggs);
    }

    @Override
    public LazyCupOfTea orderBy(String... columns) {
        if (columns != null && columns.length > 0) {
            this.orderColumns = Arrays.asList(columns);
        }
        return this;
    }

    public LazyCupOfTea sort(String... columns) {
        return orderBy(columns);
    }

    @Override
    public LazyCupOfTea leftJoin(CupOfTea other, String... on) {
        if (other == null) {
            throw new IllegalArgumentException("Right DataFrame cannot be null");
        }
        if (on == null || on.length == 0) {
            throw new IllegalArgumentException("At least one join key must be specified");
        }
        return leftJoin(other, Arrays.asList(on), Arrays.asList(on));
    }

    @Override
    public LazyCupOfTea leftJoin(CupOfTea other, List<String> on) {
        return leftJoin(other, on, on);
    }

    @Override
    public LazyCupOfTea leftJoin(CupOfTea other, String leftOn, String rightOn) {
        return leftJoin(other, Collections.singletonList(leftOn), Collections.singletonList(rightOn));
    }

    @Override
    public LazyCupOfTea leftJoin(CupOfTea other, List<String> leftOn, List<String> rightOn) {
        if (other == null) {
            throw new IllegalArgumentException("Right DataFrame cannot be null");
        }
        if (leftOn == null || rightOn == null || leftOn.isEmpty() || leftOn.size() != rightOn.size()) {
            throw new IllegalArgumentException("Join key lists must be non-empty and of equal length");
        }
        this.joinTable = other;
        this.joinLeftOn = new ArrayList<>(leftOn);
        this.joinRightOn = new ArrayList<>(rightOn);
        return this;
    }

    @Override
    public LazyDataFrameWriter write() {
        return new LazyDataFrameWriter(this);
    }

    LazyCupOfTea withGroupBy(LazyGroupBy groupBy) {
        this.groupBy = groupBy;
        return this;
    }

    // --- Configuration ---

    @Override
    public LazyCupOfTea parallel() {
        this.parallel = true;
        return this;
    }

    @Override
    public LazyCupOfTea parallel(ExecutorService executor) {
        this.parallel = true;
        this.executor = executor;
        return this;
    }

    @Override
    public LazyCupOfTea sequential() {
        this.parallel = false;
        return this;
    }

    @Override
    public LazyCupOfTea batchSize(int batchSize) {
        if (batchSize > 0) {
            this.batchSize = batchSize;
        }
        return this;
    }

    @Override
    public LazyCupOfTea chunkSize(int chunkSizeBytes) {
        if (chunkSizeBytes > 0) {
            this.chunkSizeBytes = chunkSizeBytes;
        }
        return this;
    }

    // --- Execution Plan & Count ---

    @Override
    public long count() {
        ScanContext context = new ScanContext(parallel, executor, batchSize, chunkSizeBytes);
        List<PartitionReader> partitions = source.getPartitions(context);
        if (partitions.isEmpty()) {
            return 0;
        }

        if (parallel && partitions.size() > 1) {
            ExecutorService exec = executor != null ? executor : ForkJoinPool.commonPool();
            List<Future<Long>> futures = new ArrayList<>(partitions.size());
            for (PartitionReader partition : partitions) {
                futures.add(exec.submit(() -> countPartition(partition)));
            }
            long total = 0;
            for (Future<Long> f : futures) {
                try {
                    total += f.get();
                } catch (InterruptedException | ExecutionException e) {
                    throw new CupOfTeaException("Failed counting partitions in parallel", e);
                }
            }
            return total;
        } else {
            long total = 0;
            for (PartitionReader partition : partitions) {
                total += countPartition(partition);
            }
            return total;
        }
    }

    private long countPartition(PartitionReader partition) {
        long count = 0;
        try (partition) {
            boolean filtersApplied = partition.hasAppliedFilters();
            CupOfTea batch;
            while ((batch = partition.nextBatch()) != null) {
                if (!filtersApplied) {
                    for (IFilter filter : filters) {
                        batch = batch.filter(filter);
                        if (batch.size() == 0) break;
                    }
                }
                count += batch.size();
            }
        } catch (IOException e) {
            throw new CupOfTeaException("I/O error during lazy count scan", e);
        }
        return count;
    }

    @Override
    public String explain() {
        StringBuilder sb = new StringBuilder();
        sb.append("LazyExecutionPlan:\n");
        sb.append("  Source: ").append(source.describe()).append("\n");
        if (!filters.isEmpty()) {
            sb.append("  Filter: ").append(filters.size()).append(" predicate(s)\n");
        }
        if (selectColumns != null) {
            sb.append("  Select: ").append(selectColumns).append("\n");
        }
        if (joinTable != null) {
            sb.append("  LeftJoin (Broadcast): on ").append(joinLeftOn).append(" = ").append(joinRightOn).append("\n");
        }
        if (groupBy != null) {
            sb.append("  GroupBy: ").append(Arrays.toString(groupBy.getColumns())).append("\n");
            if (groupBy.getAggregates() != null) {
                sb.append("  Aggregations: ").append(Arrays.toString(groupBy.getAggregates())).append("\n");
            }
        } else if (aggregates != null) {
            sb.append("  Aggregations (Global): ").append(Arrays.toString(aggregates)).append("\n");
        }
        if (limit >= 0) {
            sb.append("  Limit: ").append(limit).append("\n");
        }
        if (orderColumns != null) {
            sb.append("  OrderBy: ").append(orderColumns).append("\n");
        }
        if (canFuseScanAggregate()) {
            sb.append("  Optimization: Fused Scan-Aggregate (StreamingDirectAggregator)\n");
        }
        sb.append("  Execution Mode: ").append(parallel ? "Parallel" : "Sequential")
          .append(" (BatchSize=").append(batchSize).append(", ChunkSize=").append(chunkSizeBytes).append(")\n");
        return sb.toString();
    }

    public boolean canFuseScanAggregate() {
        boolean hasGroupBy = groupBy != null;
        boolean hasAgg = (hasGroupBy && groupBy.getAggregates() != null && groupBy.getAggregates().length > 0)
                || (aggregates != null && aggregates.length > 0);
        return hasAgg && filters.isEmpty() && limit < 0 && selectColumns == null && joinTable == null;
    }

    public boolean canStreamSink() {
        boolean hasGroupBy = groupBy != null;
        boolean hasAgg = (hasGroupBy && groupBy.getAggregates() != null && groupBy.getAggregates().length > 0)
                || (aggregates != null && aggregates.length > 0);
        return !hasAgg && (orderColumns == null || orderColumns.isEmpty());
    }

    // --- Materialization (collect) ---

    @Override
    public CupOfTea collect() {
        ScanContext context = createScanContext();
        List<PartitionReader> partitions = source.getPartitions(context);

        boolean hasGroupBy = groupBy != null;
        boolean hasAgg = (hasGroupBy && groupBy.getAggregates() != null && groupBy.getAggregates().length > 0)
                || (aggregates != null && aggregates.length > 0);

        if (hasAgg) {
            return collectAggregates(partitions, context);
        } else {
            return collectRows(partitions);
        }
    }

    private ScanContext createScanContext() {
        List<String> projCols = null;
        long mask = -1L;

        if (selectColumns != null && !selectColumns.isEmpty() && joinTable == null) {
            projCols = selectColumns;
        } else if (canFuseScanAggregate()) {
            List<String> needed = new ArrayList<>();
            if (groupBy != null) {
                for (String g : groupBy.getColumns()) {
                    if (g != null && !needed.contains(g)) needed.add(g);
                }
            }
            Aggregate[] aggs = (groupBy != null && groupBy.getAggregates() != null) ? groupBy.getAggregates() : aggregates;
            if (aggs != null) {
                for (Aggregate agg : aggs) {
                    String col = agg.getColumn();
                    if (col != null && !needed.contains(col)) needed.add(col);
                }
            }
            if (!needed.isEmpty()) {
                projCols = needed;
            }
        }

        List<Column> headers = source.getHeaders();
        if (projCols != null && headers != null && !headers.isEmpty() && headers.size() <= 64) {
            long m = 0L;
            for (int i = 0; i < headers.size(); i++) {
                String h = headers.get(i).columnName();
                if (projCols.contains(h)) {
                    m |= (1L << i);
                }
            }
            mask = m;
        }

        return new ScanContext(parallel, executor, batchSize, chunkSizeBytes, projCols, mask, filters);
    }

    private CupOfTea collectAggregates(List<PartitionReader> partitions, ScanContext context) {
        String[] groupCols = groupBy != null ? groupBy.getColumns() : new String[0];
        Aggregate[] aggs = groupBy != null ? groupBy.getAggregates() : aggregates;
        List<Column> headers = source.getHeaders();

        if (partitions.isEmpty()) {
            CompactRunningGroupBy emptyState = new CompactRunningGroupBy(groupCols, aggs, headers);
            return emptyState.finish();
        }

        boolean fused = canFuseScanAggregate();

        if (parallel && partitions.size() > 1) {
            ExecutorService exec = executor != null ? executor : ForkJoinPool.commonPool();
            List<Future<CompactRunningGroupBy>> futures = new ArrayList<>(partitions.size());

            for (PartitionReader partition : partitions) {
                futures.add(exec.submit(() -> {
                    if (fused) {
                        StreamingDirectAggregator localState = new StreamingDirectAggregator(groupCols, aggs, headers);
                        try (partition) {
                            partition.aggregateDirect(localState);
                        }
                        return localState;
                    } else {
                        CompactRunningGroupBy localState = new CompactRunningGroupBy(groupCols, aggs, headers);
                        try (partition) {
                            boolean filtersApplied = partition.hasAppliedFilters();
                            CupOfTea batch;
                            while ((batch = partition.nextBatch()) != null) {
                                if (!filtersApplied) {
                                    for (IFilter filter : filters) {
                                        batch = batch.filter(filter);
                                        if (batch.size() == 0) break;
                                    }
                                }
                                if (batch.size() > 0) {
                                    localState.accumulateBatch(batch);
                                }
                            }
                        }
                        return localState;
                    }
                }));
            }

            List<CompactRunningGroupBy> states = new ArrayList<>(futures.size());
            for (Future<CompactRunningGroupBy> future : futures) {
                try {
                    states.add(future.get());
                } catch (InterruptedException | ExecutionException e) {
                    throw new CupOfTeaException("Parallel partition aggregation error", e);
                }
            }

            // Hierarchical tree reduction
            while (states.size() > 1) {
                List<CompactRunningGroupBy> nextRound = new ArrayList<>((states.size() + 1) / 2);
                for (int i = 0; i < states.size(); i += 2) {
                    if (i + 1 < states.size()) {
                        CompactRunningGroupBy left = states.get(i);
                        left.merge(states.get(i + 1));
                        nextRound.add(left);
                    } else {
                        nextRound.add(states.get(i));
                    }
                }
                states = nextRound;
            }

            CompactRunningGroupBy globalState = states.isEmpty() ? null : states.get(0);

            CupOfTea result = globalState != null ? globalState.finish() : new CupOfTea();
            if (orderColumns != null && !orderColumns.isEmpty()) {
                result = result.orderBy(orderColumns.toArray(new String[0]));
            }
            return result;
        } else {
            if (fused) {
                StreamingDirectAggregator state = new StreamingDirectAggregator(groupCols, aggs, headers);
                for (PartitionReader partition : partitions) {
                    try (partition) {
                        partition.aggregateDirect(state);
                    } catch (IOException e) {
                        throw new CupOfTeaException("I/O error during fused streaming aggregation", e);
                    }
                }
                CupOfTea result = state.finish();
                if (orderColumns != null && !orderColumns.isEmpty()) {
                    result = result.orderBy(orderColumns.toArray(new String[0]));
                }
                return result;
            } else {
                CompactRunningGroupBy state = new CompactRunningGroupBy(groupCols, aggs, headers);
                for (PartitionReader partition : partitions) {
                    try (partition) {
                        boolean filtersApplied = partition.hasAppliedFilters();
                        CupOfTea batch;
                        while ((batch = partition.nextBatch()) != null) {
                            if (!filtersApplied) {
                                for (IFilter filter : filters) {
                                    batch = batch.filter(filter);
                                    if (batch.size() == 0) break;
                                }
                            }
                            if (batch.size() > 0) {
                                state.accumulateBatch(batch);
                            }
                        }
                    } catch (IOException e) {
                        throw new CupOfTeaException("I/O error during streaming aggregation", e);
                    }
                }

                CupOfTea result = state.finish();
                if (orderColumns != null && !orderColumns.isEmpty()) {
                    result = result.orderBy(orderColumns.toArray(new String[0]));
                }
                return result;
            }
        }
    }

    /**
     * Streams partitions through filter/join/projection operators directly into a {@link BatchSink}
     * without materializing the full dataset in memory.
     */
    public void sinkTo(StreamingFormatWriter writer, WriteOptions writeOptions) {
        if (writer == null) {
            throw new IllegalArgumentException("StreamingFormatWriter cannot be null");
        }
        if (writeOptions == null) {
            throw new IllegalArgumentException("WriteOptions cannot be null");
        }

        ScanContext context = createScanContext();
        List<PartitionReader> partitions = source.getPartitions(context);

        WriteOptions effectiveOptions = writeOptions;
        if (writeOptions.getOption("schema") == null && joinTable == null) {
            Schema projectedSchema = resolveProjectedSchema();
            if (projectedSchema != null) {
                effectiveOptions = WriteOptions.builder()
                        .file(writeOptions.getFile())
                        .path(writeOptions.getPath())
                        .uri(writeOptions.getUri())
                        .options(writeOptions.getOptions())
                        .option("schema", projectedSchema)
                        .build();
            }
        }

        long remaining = limit >= 0 ? limit : Long.MAX_VALUE;
        try (BatchSink sink = writer.open(effectiveOptions)) {
            for (PartitionReader partition : partitions) {
                try (partition) {
                    boolean filtersApplied = partition.hasAppliedFilters();
                    CupOfTea batch;
                    while (remaining > 0 && (batch = partition.nextBatch()) != null) {
                        batch = processBatch(batch, filtersApplied);
                        if (batch.size() > 0) {
                            if (batch.size() > remaining) {
                                batch = batch.head((int) remaining);
                            }
                            remaining -= batch.size();
                            sink.writeBatch(batch);
                        }
                    }
                }
                if (remaining <= 0) {
                    break;
                }
            }
            sink.finish();
        } catch (IOException e) {
            throw new ExportException("I/O error during lazy streaming sink: " + ErrorSanitizer.sanitizeMessage(e.getMessage()), e);
        } finally {
            closePartitionsQuietly(partitions);
        }
    }

    private Schema resolveProjectedSchema() {
        Schema sourceSchema = source.getSchema();
        if (sourceSchema == null || selectColumns == null || selectColumns.isEmpty()) {
            return sourceSchema;
        }
        List<Column> projected = new ArrayList<>(selectColumns.size());
        for (String colName : selectColumns) {
            Column col = sourceSchema.getColumn(colName);
            if (col != null) {
                projected.add(col);
            }
        }
        return projected.isEmpty() ? sourceSchema : new Schema(projected);
    }

    private CupOfTea processBatch(CupOfTea batch, boolean filtersApplied) {
        if (!filtersApplied && !filters.isEmpty()) {
            for (IFilter filter : filters) {
                batch = batch.filter(filter);
                if (batch.size() == 0) {
                    return batch;
                }
            }
        }
        if (joinTable != null && batch.size() > 0) {
            batch = batch.leftJoin(joinTable, joinLeftOn, joinRightOn);
        }
        if (selectColumns != null && !selectColumns.isEmpty() && batch.getHeaders().size() > selectColumns.size()) {
            batch = batch.select(selectColumns);
        }
        return batch;
    }

    private static void closePartitionsQuietly(List<PartitionReader> partitions) {
        for (PartitionReader partition : partitions) {
            try {
                partition.close();
            } catch (IOException ignored) {
            }
        }
    }

    private CupOfTea collectRows(List<PartitionReader> partitions) {
        List<CupOfTea> collected = new ArrayList<>();
        long remaining = limit >= 0 ? limit : Long.MAX_VALUE;

        if (parallel && partitions.size() > 1 && filters.isEmpty() && limit < 0) {
            ExecutorService exec = executor != null ? executor : ForkJoinPool.commonPool();
            List<Future<List<CupOfTea>>> futures = new ArrayList<>(partitions.size());
            for (PartitionReader partition : partitions) {
                futures.add(exec.submit(() -> {
                    List<CupOfTea> partCollected = new ArrayList<>();
                    try (partition) {
                        CupOfTea batch;
                        while ((batch = partition.nextBatch()) != null) {
                            batch = processBatch(batch, true);
                            if (batch.size() > 0) {
                                partCollected.add(batch);
                            }
                        }
                    } catch (IOException e) {
                        throw new CupOfTeaException("I/O error during parallel lazy collect", e);
                    }
                    return partCollected;
                }));
            }

            for (Future<List<CupOfTea>> f : futures) {
                try {
                    List<CupOfTea> batches = f.get();
                    if (batches != null && !batches.isEmpty()) {
                        for (CupOfTea b : batches) {
                            if (b != null && b.size() > 0) {
                                collected.add(b);
                            }
                        }
                    }
                } catch (InterruptedException | ExecutionException e) {
                    throw new CupOfTeaException("Parallel partition collect error", e);
                }
            }
        } else {
            try {
                for (PartitionReader partition : partitions) {
                    try (partition) {
                        boolean filtersApplied = partition.hasAppliedFilters();
                        CupOfTea batch;
                        while ((batch = partition.nextBatch()) != null && remaining > 0) {
                            batch = processBatch(batch, filtersApplied);
                            if (batch.size() > 0) {
                                if (batch.size() > remaining) {
                                    batch = batch.head((int) remaining);
                                }
                                remaining -= batch.size();
                                collected.add(batch);
                            }
                        }
                    } catch (IOException e) {
                        throw new CupOfTeaException("I/O error during lazy collect", e);
                    }
                    if (remaining <= 0) break;
                }
            } finally {
                closePartitionsQuietly(partitions);
            }
        }

        if (collected.isEmpty()) {
            Schema schema = resolveProjectedSchema();
            return schema != null ? new CupOfTea(schema) : new CupOfTea();
        }

        CupOfTea result = CupOfTea.concat(collected);
        if (orderColumns != null && !orderColumns.isEmpty()) {
            result = result.orderBy(orderColumns.toArray(new String[0]));
        }
        return result;
    }
}
