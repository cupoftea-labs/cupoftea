---
title: Columnar Engine & Memory Layout — CupOfTea Java DataFrame
description: Contiguous primitive ColumnVector arrays, BitSet null bitmasks, AMAC software prefetching, and zero-boxing vector access in CupOfTea.
---

# Columnar Engine & Memory Layout

Traditional Java DataFrame implementations typically represent tables as `List<Map<String, Object>>` or arrays of boxed objects (`Object[]`). While flexible, this approach incurs substantial overhead:
1. **Per-cell heap allocation**: Every single primitive (`int`, `double`, `boolean`) is boxed into an `Integer`, `Double`, etc.
2. **Poor cache locality**: Row objects are scattered unpredictably across the JVM heap.
3. **High garbage collection pressure**: Hundreds of thousands of short-lived objects.

**CupOfTea** uses a dedicated **Columnar Engine** (`ColumnVector`) architecture.

---

## 🏗️ Architecture

```mermaid
classDiagram
    class ColumnVector {
        <<abstract>>
        +int size()
        +boolean isNull(int row)
        +void setNull(int row)
        +Object get(int row)
    }

    class IntColumnVector {
        -int[] data
        -BitSet nulls
        +int getInt(int row)
    }

    class DoubleColumnVector {
        -double[] data
        -BitSet nulls
        +double getDouble(int row)
    }

    class LongColumnVector {
        -long[] data
        -BitSet nulls
        +long getLong(int row)
    }

    class FloatColumnVector {
        -float[] data
        -BitSet nulls
        +float getFloat(int row)
    }

    class BooleanColumnVector {
        -boolean[] data
        -BitSet nulls
        +boolean getBoolean(int row)
    }

    class StringColumnVector {
        -byte[] values
        -int[] offsets
        -BitSet nulls
        +String getString(int row)
        +int hashRow(int row)
        +boolean rowsEqual(int rowA, int rowB)
    }

    class ObjectColumnVector {
        -Object[] data
        -BitSet nulls
    }

    ColumnVector <|-- IntColumnVector
    ColumnVector <|-- DoubleColumnVector
    ColumnVector <|-- LongColumnVector
    ColumnVector <|-- FloatColumnVector
    ColumnVector <|-- BooleanColumnVector
    ColumnVector <|-- StringColumnVector
    ColumnVector <|-- ObjectColumnVector
```

---

## 🚀 Key Advantages

### 1. Primitive Contiguous Storage
- Data is stored in typed Java primitive arrays (`int[]`, `double[]`, `long[]`, `float[]`, `boolean[]`).
- Reads and iterations operate directly on continuous memory segments, maximizing L1/L2 CPU cache prefetching.

### 2. Space-Efficient Null Bitmasks
- Missing values are tracked using a compact `java.util.BitSet`.
- Rather than setting object pointers to `null`, a single bit per row indicates whether a value is present or absent.
- 1 million rows require only ~122 KB of null bitmask memory per column.

### 3. Minimized GC Pressure
- Primitive arrays are allocated in chunks. Transforming or filtering columnar vectors creates far fewer object allocations, dramatically easing JVM GC pauses on large datasets.

### 4. Zero-Allocation GroupBy Engine
- Traditional dataframe grouping creates millions of heap objects (`Map<List<Object>, List<Integer>>`).
- CupOfTea utilizes an open-addressing primitive hash table (`GroupHashTable`) storing representative row indices in contiguous `int[]` arrays.
- Aggregate reductions (`sum`, `mean`, `min`, `max`, `count`) accumulate single-pass updates directly into primitive arrays (`double[]`, `long[]`, `int[]`) and populate destination `ColumnVector` instances without boxing or creating row-level objects.

### 5. Software Prefetching via Interleaved Probing (AMAC)
- When hash tables exceed Last-Level Cache (LLC, threshold $\ge 32,768$ entries), memory access latency to main RAM causes CPU execution pipeline stalls.
- CupOfTea employs Asynchronous Memory Access Chaining (AMAC) / Interleaved Probing with prefetch distance $K = 8$:
  - In `DataFrameJoiner` (`IntHashJoinIndex`, `LongHashJoinIndex`, and `StringHashJoinIndex`), batch probing interleaves bucket resolution and collision traversal across 8 keys simultaneously.
  - In `GroupHashTable` / `GroupBy`, `findOrInsertBatch` processes keys in interleaved windows of 8 elements.
  - This overlaps memory stall cycles across modern CPU Line Fill Buffers (Memory-Level Parallelism), achieving high throughput even on out-of-cache join and partition workloads.
  - Small hash tables fitting in L2/L3 cache automatically bypass the buffer overhead via scalar fast paths.

---

## ⚡ Direct Vector Access

The engine exposes typed vector methods directly to eliminate auto-unboxing in hot paths:

```java
ColumnVector intVector = df.getColumnVector("id");
for (int i = 0; i < intVector.size(); i++) {
    if (!intVector.isNull(i)) {
        int val = intVector.getInt(i); // zero unboxing overhead
        // perform calculation
    }
}
```

To inspect columns with their logical `DataType` tags or stream batches into custom sinks without row materialization (`@ApiStatus.Experimental`):

```java
df.forEachColumn((col, vec) -> {
    DataType tag = vec.getDataType(); // INT, DOUBLE, STRING, DATE, ...
    // read unboxed values from vec
});

df.consumeColumnar((schema, columns, rowCount) -> {
    // process List<ColumnVector> directly
});
```

> **Prefer columnar sink; row `getRow` is for random access / small data.**
