package com.cupoftea.importers.configurations;

import java.util.HashSet;
import java.util.Set;

import com.cupoftea.table.Schema;

public class ExcelImporterConfiguration {

    public static final double DEFAULT_MIN_INFLATE_RATIO = 0.01d;
    public static final long DEFAULT_MAX_ENTRY_SIZE = 0xFFFFFFFFL; // ~4 GiB (Apache POI default)

    private boolean hasHeaders = true;
    private boolean inferTypes = true;
    private Schema schema = null;
    private int sheetIndex = 0;
    private String sheetName = null;
    private Set<String> naStrings = new HashSet<>(Set.of("NA", "N/A", "null", "NULL", "#N/A"));
    private boolean preserveEmptyStrings = true;
    private double minInflateRatio = DEFAULT_MIN_INFLATE_RATIO;
    private long maxEntrySize = DEFAULT_MAX_ENTRY_SIZE;
    private boolean minInflateRatioConfigured = false;
    private boolean maxEntrySizeConfigured = false;

    public boolean isHasHeaders() {
        return this.hasHeaders;
    }

    public boolean isInferTypes() {
        return this.inferTypes;
    }

    public Schema getSchema() {
        return this.schema;
    }

    public int getSheetIndex() {
        return this.sheetIndex;
    }

    public String getSheetName() {
        return this.sheetName;
    }

    public Set<String> getNaStrings() {
        return this.naStrings;
    }

    public boolean isPreserveEmptyStrings() {
        return this.preserveEmptyStrings;
    }

    public ExcelImporterConfiguration setHasHeaders(boolean hasHeaders) {
        this.hasHeaders = hasHeaders;
        return this;
    }

    public ExcelImporterConfiguration setInferTypes(boolean inferTypes) {
        this.inferTypes = inferTypes;
        return this;
    }

    public ExcelImporterConfiguration setSchema(Schema schema) {
        this.schema = schema;
        return this;
    }

    public ExcelImporterConfiguration setSheetIndex(int sheetIndex) {
        this.sheetIndex = sheetIndex;
        this.sheetName = null;
        return this;
    }

    public ExcelImporterConfiguration setSheetName(String sheetName) {
        this.sheetName = sheetName;
        return this;
    }

    public ExcelImporterConfiguration setNaStrings(Set<String> naStrings) {
        this.naStrings = naStrings != null ? new HashSet<>(naStrings) : new HashSet<>();
        return this;
    }

    public ExcelImporterConfiguration setPreserveEmptyStrings(boolean preserveEmptyStrings) {
        this.preserveEmptyStrings = preserveEmptyStrings;
        return this;
    }

    /**
     * Returns the minimum allowed ratio between compressed and uncompressed OOXML entry size
     * enforced via Apache POI {@code ZipSecureFile} to prevent zip bombs (default {@code 0.01}).
     */
    public double getMinInflateRatio() {
        return this.minInflateRatio;
    }

    /**
     * Sets the minimum allowed ratio between compressed and uncompressed OOXML entry size
     * (default {@code 0.01}). Lower values allow higher compression ratios; {@code 0.0} disables the check.
     * <p><strong>Note:</strong> Apache POI configures {@code ZipSecureFile} via global static JVM settings,
     * so overriding this value affects concurrent POI operations in the same JVM.</p>
     */
    public ExcelImporterConfiguration setMinInflateRatio(double minInflateRatio) {
        if (minInflateRatio < 0.0d || minInflateRatio > 1.0d || Double.isNaN(minInflateRatio)) {
            throw new IllegalArgumentException("minInflateRatio must be between 0.0 and 1.0");
        }
        this.minInflateRatio = minInflateRatio;
        this.minInflateRatioConfigured = true;
        return this;
    }

    public boolean isMinInflateRatioConfigured() {
        return this.minInflateRatioConfigured;
    }

    /**
     * Returns the maximum allowed uncompressed size in bytes for a single OOXML ZIP entry
     * enforced via Apache POI {@code ZipSecureFile} (default ~4 GiB, matching Apache POI).
     */
    public long getMaxEntrySize() {
        return this.maxEntrySize;
    }

    /**
     * Sets the maximum allowed uncompressed size in bytes for a single OOXML ZIP entry
     * (default ~4 GiB, matching Apache POI). Lower this value when importing untrusted spreadsheets
     * to bound worst-case uncompressed memory/disk expansion.
     * <p><strong>Note:</strong> Apache POI configures {@code ZipSecureFile} via global static JVM settings,
     * so overriding this value affects concurrent POI operations in the same JVM.</p>
     */
    public ExcelImporterConfiguration setMaxEntrySize(long maxEntrySize) {
        if (maxEntrySize <= 0L) {
            throw new IllegalArgumentException("maxEntrySize must be positive");
        }
        this.maxEntrySize = maxEntrySize;
        this.maxEntrySizeConfigured = true;
        return this;
    }

    public boolean isMaxEntrySizeConfigured() {
        return this.maxEntrySizeConfigured;
    }
}
