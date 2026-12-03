package com.cupoftea.table.vector;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.cupoftea.CupOfTea;
import com.cupoftea.spi.BatchSink;
import com.cupoftea.spi.ColumnarBatchConsumer;
import com.cupoftea.table.Column;
import com.cupoftea.table.DataType;
import com.cupoftea.table.Schema;

class ColumnarReadApiTest {

    @Test
    void exposesNonBoxedColumnVectorsAndTypeTags() {
        Schema schema = Schema.of(
                "id", DataType.INT,
                "amount", DataType.DOUBLE,
                "label", DataType.STRING,
                "dt", DataType.DATE,
                "price", DataType.DECIMAL
        );

        IntColumnVector ids = new IntColumnVector("id", 3, false);
        ids.appendInt(10);
        ids.appendInt(20);
        ids.appendInt(30);

        DoubleColumnVector amounts = new DoubleColumnVector("amount", 3, true);
        amounts.appendDouble(1.5);
        amounts.appendNull();
        amounts.appendDouble(3.5);

        StringColumnVector labels = new StringColumnVector("label", 3, false);
        labels.appendString("alpha");
        labels.appendString("beta");
        labels.appendString("gamma");

        ObjectColumnVector dates = new ObjectColumnVector("dt", LocalDate.class, 3, false);
        dates.appendObject(LocalDate.of(2026, 1, 1));
        dates.appendObject(LocalDate.of(2026, 1, 2));
        dates.appendObject(LocalDate.of(2026, 1, 3));

        ObjectColumnVector prices = new ObjectColumnVector("price", BigDecimal.class, 3, false);
        prices.appendObject(new BigDecimal("10.25"));
        prices.appendObject(new BigDecimal("20.50"));
        prices.appendObject(new BigDecimal("30.75"));

        CupOfTea df = CupOfTea.fromVectors(List.of(ids, amounts, labels, dates, prices));

        assertThat(df.getColumnVector("id").getDataType()).isEqualTo(DataType.INT);
        assertThat(df.getColumnVector("id").getInt(1)).isEqualTo(20);
        assertThat(df.getColumnVector("amount").getDataType()).isEqualTo(DataType.DOUBLE);
        assertThat(df.getColumnVector("amount").isNull(1)).isTrue();
        assertThat(df.getColumnVector("amount").getDouble(2)).isEqualTo(3.5);
        assertThat(df.getColumnVector("label").getDataType()).isEqualTo(DataType.STRING);
        assertThat(df.getColumnVector("label").getString(0)).isEqualTo("alpha");
        assertThat(df.getColumnVector("dt").getDataType()).isEqualTo(DataType.DATE);
        assertThat(df.getColumnVector("price").getDataType()).isEqualTo(DataType.DECIMAL);

        List<String> visited = new ArrayList<>();
        df.forEachColumn((col, vec) -> {
            visited.add(col.columnName() + ":" + col.dataType() + ":" + vec.size());
            assertThat(col.dataType()).isEqualTo(vec.getDataType());
        });
        assertThat(visited).containsExactly(
                "id:INT:3",
                "amount:DOUBLE:3",
                "label:STRING:3",
                "dt:DATE:3",
                "price:DECIMAL:3"
        );
        assertThat(df.getSchema().getColumns()).hasSameSizeAs(schema.getColumns());
    }

    @Test
    void consumeColumnarAndBatchSinkAdapterForwardSchemaAndVectors() throws IOException {
        IntColumnVector ids = new IntColumnVector("id", 2, false);
        ids.appendInt(1);
        ids.appendInt(2);
        DoubleColumnVector vals = new DoubleColumnVector("val", 2, false);
        vals.appendDouble(4.2);
        vals.appendDouble(8.4);

        CupOfTea df = CupOfTea.fromVectors(List.of(ids, vals));
        List<Integer> observedRows = new ArrayList<>();
        ByteArrayOutputStream log = new ByteArrayOutputStream();

        ColumnarBatchConsumer consumer = (schema, columns, rowCount) -> {
            observedRows.add(rowCount);
            assertThat(schema.getColumns()).extracting(Column::columnName).containsExactly("id", "val");
            assertThat(columns).hasSize(2);
            for (int r = 0; r < rowCount; r++) {
                log.write((columns.get(0).getInt(r) + "=" + columns.get(1).getDouble(r) + "\n").getBytes());
            }
        };

        df.consumeColumnar(consumer);
        try (BatchSink sink = consumer.asBatchSink()) {
            sink.writeBatch(df);
            sink.finish();
        }

        assertThat(observedRows).containsExactly(2, 2);
        assertThat(log.toString()).isEqualTo("1=4.2\n2=8.4\n1=4.2\n2=8.4\n");
    }
}
