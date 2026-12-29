package com.cupoftea.table;

import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.NotSerializableException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

import com.cupoftea.CupOfTea;
import com.cupoftea.table.interfaces.IDataFrame;

/**
 * Label/Index-based indexer for selection (similar to pandas loc).
 * <p>
 * Requires an index column to be designated via {@link CupOfTea#setIndex(String)}.
 */
public class Loc implements Serializable {

    private static final long serialVersionUID = 1L;

    private final CupOfTea cupOfTea;
    private final IDataFrame dataFrame;

    public Loc(CupOfTea cupOfTea, IDataFrame dataFrame) {
        this.cupOfTea = cupOfTea;
        this.dataFrame = dataFrame;
    }

    /**
     * Returns the {@link Row} matching the specified index key.
     */
    public Row row(Object key) {
        return this.dataFrame.loc(key);
    }

    /**
     * Alias for {@link #row(Object)}.
     */
    public Row get(Object key) {
        return row(key);
    }

    /**
     * Returns the cell value for the given index key and column name.
     */
    public Object cell(Object key, String column) {
        return this.dataFrame.loc(key, column);
    }

    /**
     * Alias for {@link #cell(Object, String)}.
     */
    public Object get(Object key, String column) {
        return cell(key, column);
    }

    /**
     * Returns a new DataFrame containing rows whose index value matches any of the specified keys.
     */
    public CupOfTea rows(Object... keys) {
        String indexCol = this.dataFrame.getIndex();
        if (indexCol == null) {
            throw new IllegalStateException("Cannot use loc without setting an index column. Call setIndex(columnName) first.");
        }
        Set<Object> keySet = new HashSet<>(Arrays.asList(keys));
        Set<String> keyStrings = new HashSet<>();
        for (Object k : keys) {
            if (k != null) {
                keyStrings.add(k.toString());
            }
        }
        DataFrame result = new DataFrame();
        result.setHeaders(new ArrayList<>(this.dataFrame.getHeaders()));
        result.setIndex(indexCol);

        int total = this.dataFrame.size();
        for (int i = 0; i < total; i++) {
            Row row = this.dataFrame.getRow(i);
            Object val = row.get(indexCol);
            if (keySet.contains(val) || (val != null && keyStrings.contains(val.toString()))) {
                result.addRow(row);
            }
        }
        return wrap(result);
    }

    private CupOfTea wrap(IDataFrame df) {
        if (this.cupOfTea != null) {
            return new CupOfTea(df, this.cupOfTea.getMutationMode());
        }
        return new CupOfTea(df);
    }

    private void writeObject(ObjectOutputStream out) throws IOException {
        throw new NotSerializableException("Loc is a live DataFrame view and cannot be serialized");
    }

    private void readObject(ObjectInputStream in) throws IOException {
        throw new InvalidObjectException("Loc is a live DataFrame view and cannot be deserialized");
    }
}
