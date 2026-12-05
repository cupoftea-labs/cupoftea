package com.cupoftea.exporters.interfaces;

import java.io.File;

import com.cupoftea.parquet.ParquetWriteConfiguration;

public interface IParquetExporter {

    void exportToParquet(File file);

    void exportToParquet(File file, ParquetWriteConfiguration configuration);

}
