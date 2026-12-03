package com.cupoftea.io;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import com.cupoftea.CupOfTea;
import com.cupoftea.spi.FormatWriter;
import com.cupoftea.spi.WriteOptions;
import com.cupoftea.table.interfaces.IDataFrame;

/**
 * Fluent API for writing data frames into various formats.
 * Example usage:
 * <pre>{@code
 * df.write().csv("data.csv");
 * }</pre>
 */
public class DataFrameWriter {

    private final IDataFrame dataFrame;
    private final Map<String, Object> options = new HashMap<>();

    public DataFrameWriter(IDataFrame dataFrame) {
        this.dataFrame = dataFrame;
    }

    public DataFrameWriter option(String key, Object value) {
        this.options.put(key, value);
        return this;
    }

    public DataFrameWriter options(Map<String, Object> options) {
        if (options != null) {
            this.options.putAll(options);
        }
        return this;
    }

    public void write(String format, WriteOptions writeOptions) {
        FormatWriter writer = FormatRegistry.requireWriter(format);
        writer.write(dataFrame, writeOptions);
    }

    private WriteOptions.Builder buildOptions() {
        return WriteOptions.builder().options(options);
    }

    // --- CSV ---

    public void csv(String path) {
        if (path != null && path.contains("://")) {
            write("csv", buildOptions().path(path).build());
            return;
        }
        csv(new File(path));
    }

    public void csv(File file) {
        write("csv", buildOptions().file(file).build());
    }

    public void csv(File file, Object configuration) {
        write("csv", buildOptions().file(file).option("configuration", configuration).build());
    }

    // --- JSON ---

    public void json(String path) {
        if (path != null && path.contains("://")) {
            write("json", buildOptions().path(path).build());
            return;
        }
        json(new File(path));
    }

    public void json(File file) {
        write("json", buildOptions().file(file).build());
    }

    public void json(File file, Object configuration) {
        write("json", buildOptions().file(file).option("configuration", configuration).build());
    }

    public void json(String path, Object configuration) {
        if (path != null && path.contains("://")) {
            write("json", buildOptions().path(path).option("configuration", configuration).build());
            return;
        }
        json(new File(path), configuration);
    }

    // --- EXCEL ---

    public void excel(String path) {
        if (path != null && path.contains("://")) {
            write("excel", buildOptions().path(path).build());
            return;
        }
        excel(new File(path));
    }

    public void excel(File file) {
        write("excel", buildOptions().file(file).build());
    }

    public void excel(File file, Object configuration) {
        write("excel", buildOptions().file(file).option("configuration", configuration).build());
    }

    public void excel(String path, Object configuration) {
        if (path != null && path.contains("://")) {
            write("excel", buildOptions().path(path).option("configuration", configuration).build());
            return;
        }
        excel(new File(path), configuration);
    }

    // --- PARQUET ---

    public void parquet(String path) {
        if (path != null && path.contains("://")) {
            write("parquet", buildOptions().path(path).build());
            return;
        }
        parquet(new File(path));
    }

    public void parquet(File file) {
        write("parquet", buildOptions().file(file).build());
    }

    public void parquet(File file, Object configuration) {
        write("parquet", buildOptions().file(file).option("configuration", configuration).build());
    }

    public void parquet(String path, Object configuration) {
        parquet(new File(path), configuration);
    }

    // --- ARROW / FEATHER ---

    public void arrow(String path) {
        if (path != null && path.contains("://")) {
            write("arrow", buildOptions().path(path).build());
            return;
        }
        arrow(new File(path));
    }

    public void arrow(File file) {
        write("arrow", buildOptions().file(file).build());
    }

    public void feather(String path) {
        if (path != null && path.contains("://")) {
            write("feather", buildOptions().path(path).build());
            return;
        }
        feather(new File(path));
    }

    public void feather(File file) {
        write("feather", buildOptions().file(file).build());
    }

    // --- SQL / JDBC ---

    public void sql(java.sql.Connection conn, String tableName) {
        write("sql", buildOptions().option("connection", conn).option("table", tableName).build());
    }

    public void sql(javax.sql.DataSource dataSource, String tableName) {
        write("sql", buildOptions().option("dataSource", dataSource).option("table", tableName).build());
    }

    // --- YAML ---

    public void yaml(String path) {
        yaml(new File(path));
    }

    public void yaml(File file) {
        write("yaml", buildOptions().file(file).build());
    }

    // --- XML ---

    public void xml(String path) {
        xml(new File(path));
    }

    public void xml(File file) {
        write("xml", buildOptions().file(file).build());
    }

    public void xml(File file, Object configuration) {
        write("xml", buildOptions().file(file).option("configuration", configuration).build());
    }

    public void xml(String path, Object configuration) {
        xml(new File(path), configuration);
    }

    public void xml(java.io.OutputStream outputStream) {
        write("xml", buildOptions().option("outputStream", outputStream).build());
    }

    public void xml(java.io.OutputStream outputStream, Object configuration) {
        write("xml", buildOptions().option("outputStream", outputStream).option("configuration", configuration).build());
    }

    public void xml(java.io.Writer writer) {
        write("xml", buildOptions().option("writer", writer).build());
    }

    public void xml(java.io.Writer writer, Object configuration) {
        write("xml", buildOptions().option("writer", writer).option("configuration", configuration).build());
    }

    // --- HTML ---

    public void html(String path) {
        if (path == null) {
            throw new IllegalArgumentException("Path cannot be null");
        }
        html(new File(path));
    }

    public void html(File file) {
        if (file == null) {
            throw new IllegalArgumentException("File cannot be null");
        }
        try {
            java.nio.file.Files.writeString(
                    file.toPath(),
                    dataFrame.toHtml(com.cupoftea.utils.configurations.TableHtmlConfiguration.builder()
                            .fullDocument(true)
                            .build()),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new com.cupoftea.exceptions.ExportException("Failed to write HTML file: " + file.getPath(), e);
        }
    }

    // --- DTO & RECORD ---

    public <T> java.util.List<T> dtos(Class<T> dtoClass) {
        return new com.cupoftea.exporters.DtoExporter(new CupOfTea(this.dataFrame)).exportToDtos(dtoClass);
    }

    public <T extends Record> java.util.List<T> records(Class<T> recordClass) {
        return new com.cupoftea.exporters.RecordExporter(new CupOfTea(this.dataFrame)).exportToRecords(recordClass);
    }

    // --- GENERIC FORMAT ---

    public void format(String format, String path) {
        if (path != null && path.contains("://")) {
            write(format, buildOptions().path(path).build());
            return;
        }
        format(format, new File(path));
    }

    public void format(String format, File file) {
        write(format, buildOptions().file(file).build());
    }
}
