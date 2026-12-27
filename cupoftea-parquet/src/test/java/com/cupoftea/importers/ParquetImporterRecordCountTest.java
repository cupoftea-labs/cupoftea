package com.cupoftea.importers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.cupoftea.exceptions.ImportException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ParquetImporterRecordCountTest {

    @ParameterizedTest
    @ValueSource(longs = {-1L, -42L, Integer.MIN_VALUE, Long.MIN_VALUE})
    void rejectsNegativeRecordCountInParquetMetadata(long negativeCount) {
        assertThatThrownBy(() -> ParquetImporter.resolveInitialCapacity(negativeCount))
                .isInstanceOf(ImportException.class)
                .hasMessageContaining("Invalid negative record count");
    }

    @Test
    void capsOversizedRecordCountToPreventPreAllocationDoS() {
        assertThat(ParquetImporter.resolveInitialCapacity(0L)).isEqualTo(0);
        assertThat(ParquetImporter.resolveInitialCapacity(500L)).isEqualTo(500);
        assertThat(ParquetImporter.resolveInitialCapacity(ParquetImporter.MAX_INITIAL_VECTOR_CAPACITY))
                .isEqualTo(ParquetImporter.MAX_INITIAL_VECTOR_CAPACITY);
        assertThat(ParquetImporter.resolveInitialCapacity(5_000_000L))
                .isEqualTo(ParquetImporter.MAX_INITIAL_VECTOR_CAPACITY);
        assertThat(ParquetImporter.resolveInitialCapacity(Long.MAX_VALUE))
                .isEqualTo(ParquetImporter.MAX_INITIAL_VECTOR_CAPACITY);
    }
}
