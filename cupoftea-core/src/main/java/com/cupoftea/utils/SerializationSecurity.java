package com.cupoftea.utils;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.util.Objects;
import java.util.Set;

/**
 * Security utility providing strict {@link ObjectInputFilter} allowlists for Java serialization
 * of CupOfTea value types ({@code Schema}, {@code Column}, {@code Index}, {@code NA},
 * {@code Categorical}, {@code Row}, {@code ColumnVector} hierarchy, and {@code ColumnVectorSlice}).
 * <p>
 * CupOfTea does not perform Java deserialization internally. Applications that explicitly
 * serialize CupOfTea value objects over untrusted or persistent channels should wrap their
 * {@link InputStream} via {@link #createObjectInputStream(InputStream)} or install
 * {@link #createFilter()} on their {@link ObjectInputStream} to block deserialization gadget chains.
 * <p>
 * <strong>Allowlist scope:</strong> The default filter allows CupOfTea value types, standard JDK
 * primitive/wrapper/collection types, and the {@code java.time.*} package prefix (including
 * {@code java.time.Ser}). {@code ObjectColumnVector} instances holding custom user-defined element
 * types outside this allowlist are rejected by default; callers that intentionally serialize custom
 * element types should compose a custom {@link ObjectInputFilter} using
 * {@link #createObjectInputStream(InputStream, ObjectInputFilter)}.
 */
public final class SerializationSecurity {

    /**
     * Default maximum object graph nesting depth.
     */
    public static final long DEFAULT_MAX_DEPTH = 16L;

    /**
     * Default maximum number of object references in a single stream.
     */
    public static final long DEFAULT_MAX_REFERENCES = 100_000L;

    /**
     * Default maximum array length permitted during deserialization.
     */
    public static final long DEFAULT_MAX_ARRAY_LENGTH = 10_000_000L;

    private static final Set<String> ALLOWED_CUPOFTEA_CLASSES = Set.of(
            "com.cupoftea.table.Schema",
            "com.cupoftea.table.Column",
            "com.cupoftea.table.DataType",
            "com.cupoftea.table.Index",
            "com.cupoftea.table.NA",
            "com.cupoftea.table.Categorical",
            "com.cupoftea.table.Row",
            "com.cupoftea.table.vector.ColumnVector",
            "com.cupoftea.table.vector.BooleanColumnVector",
            "com.cupoftea.table.vector.CategoricalColumnVector",
            "com.cupoftea.table.vector.DictionaryColumnVector",
            "com.cupoftea.table.vector.DoubleColumnVector",
            "com.cupoftea.table.vector.FloatColumnVector",
            "com.cupoftea.table.vector.IntColumnVector",
            "com.cupoftea.table.vector.LongColumnVector",
            "com.cupoftea.table.vector.ObjectColumnVector",
            "com.cupoftea.table.vector.StringColumnVector",
            "com.cupoftea.table.vector.ColumnVectorSlice"
    );

    private static final Set<String> ALLOWED_JDK_CLASSES = Set.of(
            "java.lang.Object",
            "java.lang.String",
            "java.lang.Number",
            "java.lang.Boolean",
            "java.lang.Byte",
            "java.lang.Short",
            "java.lang.Integer",
            "java.lang.Long",
            "java.lang.Float",
            "java.lang.Double",
            "java.lang.Character",
            "java.lang.Enum",
            "java.lang.Record",
            "java.lang.Class",
            "java.math.BigDecimal",
            "java.math.BigInteger",
            "java.util.BitSet",
            "java.util.Date",
            "java.util.ArrayList",
            "java.util.HashMap",
            "java.util.LinkedHashMap",
            "java.util.Map$Entry",
            "java.util.Collections$EmptyList",
            "java.util.Collections$EmptyMap",
            "java.util.Collections$SingletonList",
            "java.util.Collections$SingletonMap",
            "java.util.Collections$UnmodifiableCollection",
            "java.util.Collections$UnmodifiableList",
            "java.util.Collections$UnmodifiableRandomAccessList",
            "java.util.Collections$UnmodifiableMap",
            "java.util.ImmutableCollections$ListN",
            "java.util.ImmutableCollections$List12",
            "java.util.ImmutableCollections$MapN",
            "java.util.ImmutableCollections$Map1",
            "java.util.ImmutableCollections$SubList",
            "java.util.CollSer"
    );

    private SerializationSecurity() {
    }

    /**
     * Creates an {@link ObjectInputFilter} with default resource limits that strictly allows only
     * CupOfTea's serializable value types and standard JDK immutable/collection value types.
     *
     * @return a strict allowlist {@link ObjectInputFilter}
     */
    public static ObjectInputFilter createFilter() {
        return createFilter(DEFAULT_MAX_DEPTH, DEFAULT_MAX_REFERENCES, DEFAULT_MAX_ARRAY_LENGTH);
    }

    /**
     * Creates an {@link ObjectInputFilter} with custom resource bounds.
     *
     * @param maxDepth       maximum object graph depth (must be positive)
     * @param maxReferences  maximum number of object references (must be positive)
     * @param maxArrayLength maximum array length (must be non-negative)
     * @return a strict allowlist {@link ObjectInputFilter}
     */
    public static ObjectInputFilter createFilter(long maxDepth, long maxReferences, long maxArrayLength) {
        if (maxDepth <= 0) {
            throw new IllegalArgumentException("maxDepth must be positive");
        }
        if (maxReferences <= 0) {
            throw new IllegalArgumentException("maxReferences must be positive");
        }
        if (maxArrayLength < 0) {
            throw new IllegalArgumentException("maxArrayLength must be non-negative");
        }
        return info -> {
            if (info.depth() > maxDepth) {
                return ObjectInputFilter.Status.REJECTED;
            }
            if (info.references() > maxReferences) {
                return ObjectInputFilter.Status.REJECTED;
            }
            if (info.arrayLength() >= 0 && info.arrayLength() > maxArrayLength) {
                return ObjectInputFilter.Status.REJECTED;
            }
            Class<?> serialClass = info.serialClass();
            if (serialClass == null) {
                return ObjectInputFilter.Status.UNDECIDED;
            }
            Class<?> baseType = serialClass;
            while (baseType.isArray()) {
                baseType = baseType.getComponentType();
            }
            if (baseType.isPrimitive()) {
                return ObjectInputFilter.Status.ALLOWED;
            }
            String name = baseType.getName();
            if (isAllowedClassName(name)) {
                return ObjectInputFilter.Status.ALLOWED;
            }
            return ObjectInputFilter.Status.REJECTED;
        };
    }

    /**
     * Creates an {@link ObjectInputStream} pre-configured with {@link #createFilter()}.
     *
     * @param in the underlying input stream
     * @return a hardened {@link ObjectInputStream}
     * @throws IOException if an I/O error occurs while reading the stream header
     */
    public static ObjectInputStream createObjectInputStream(InputStream in) throws IOException {
        return createObjectInputStream(in, createFilter());
    }

    /**
     * Creates an {@link ObjectInputStream} pre-configured with the supplied {@link ObjectInputFilter}.
     *
     * @param in     the underlying input stream
     * @param filter the filter to install on the stream
     * @return a hardened {@link ObjectInputStream}
     * @throws IOException if an I/O error occurs while reading the stream header
     */
    public static ObjectInputStream createObjectInputStream(InputStream in, ObjectInputFilter filter) throws IOException {
        Objects.requireNonNull(in, "InputStream cannot be null");
        Objects.requireNonNull(filter, "ObjectInputFilter cannot be null");
        ObjectInputStream ois = new ObjectInputStream(in);
        ois.setObjectInputFilter(filter);
        return ois;
    }

    private static boolean isAllowedClassName(String name) {
        if (ALLOWED_CUPOFTEA_CLASSES.contains(name) || ALLOWED_JDK_CLASSES.contains(name)) {
            return true;
        }
        // Allow java.time value types and their serialization proxy (java.time.Ser)
        return name.startsWith("java.time.");
    }
}
