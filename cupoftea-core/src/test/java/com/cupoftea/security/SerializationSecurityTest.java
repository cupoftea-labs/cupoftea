package com.cupoftea.security;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InvalidClassException;
import java.io.InvalidObjectException;
import java.io.NotSerializableException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.cupoftea.CupOfTea;
import com.cupoftea.table.Categorical;
import com.cupoftea.table.ColumnRef;
import com.cupoftea.table.ILoc;
import com.cupoftea.table.Index;
import com.cupoftea.table.Loc;
import com.cupoftea.table.NA;
import com.cupoftea.table.Row;
import com.cupoftea.table.Schema;
import com.cupoftea.table.vector.IntColumnVector;
import com.cupoftea.table.vector.StringAccessor;
import com.cupoftea.table.vector.StringColumnVector;
import com.cupoftea.table.vector.TemporalAccessor;
import com.cupoftea.utils.SerializationSecurity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SerializationSecurityTest {

    private static final class UntrustedGadget implements Serializable {
        private static final long serialVersionUID = 1L;
        private final String payload;

        UntrustedGadget(String payload) {
            this.payload = payload;
        }
    }

    private static byte[] serialize(Object obj) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(obj);
        }
        return baos.toByteArray();
    }

    private static Object deserializeSafe(byte[] bytes) throws Exception {
        try (ObjectInputStream ois = SerializationSecurity.createObjectInputStream(new ByteArrayInputStream(bytes))) {
            return ois.readObject();
        }
    }

    @Test
    void naPreservesSingletonIdentityAcrossSerialization() throws Exception {
        byte[] bytes = serialize(NA.INSTANCE);
        Object deserialized = deserializeSafe(bytes);
        assertSame(NA.INSTANCE, deserialized);
    }

    @Test
    void allowedValueTypesRoundTripWithStrictFilter() throws Exception {
        Schema schema = Schema.of("id", Schema.INT, "name", Schema.STRING);
        assertEquals(schema, deserializeSafe(serialize(schema)));

        Index index = new Index("id");
        assertEquals(index, deserializeSafe(serialize(index)));

        Categorical cat = Categorical.of("gold");
        assertEquals(cat, deserializeSafe(serialize(cat)));

        Row mapRow = Row.of("id", 42, "name", "alice");
        Row restoredMapRow = (Row) deserializeSafe(serialize(mapRow));
        assertEquals(42, restoredMapRow.get("id"));
        assertEquals("alice", restoredMapRow.get("name"));

        IntColumnVector ints = new IntColumnVector("id", 2, true);
        ints.appendInt(10);
        ints.appendNull();
        IntColumnVector restoredInts = (IntColumnVector) deserializeSafe(serialize(ints));
        assertEquals(2, restoredInts.size());
        assertEquals(10, restoredInts.getInt(0));
        assertTrue(restoredInts.isNull(1));

        StringColumnVector strs = new StringColumnVector("name", 2, true);
        strs.appendObject("alpha");
        strs.appendObject("beta");
        Row vectorRow = new Row(
                new com.cupoftea.table.vector.ColumnVector[] { ints, strs },
                Map.of("id", 0, "name", 1),
                List.of("id", "name"),
                0
        );
        Row restoredVectorRow = (Row) deserializeSafe(serialize(vectorRow));
        assertEquals(10, restoredVectorRow.get("id"));
        assertEquals("alpha", restoredVectorRow.get("name"));
    }

    @Test
    void liveViewsAndAccessorsRejectSerialization() {
        CupOfTea df = new CupOfTea(Schema.of("id", Schema.INT, "name", Schema.STRING));
        df.addRow(Row.of("id", 1, "name", "alice"));
        ILoc iloc = df.iloc();
        Loc loc = df.loc();
        ColumnRef colRef = df.col("name");
        StringAccessor strAccessor = colRef.str();
        TemporalAccessor dtAccessor = colRef.dt();

        assertThrows(NotSerializableException.class, () -> serialize(iloc));
        assertThrows(NotSerializableException.class, () -> serialize(loc));
        assertThrows(NotSerializableException.class, () -> serialize(colRef));
        assertThrows(NotSerializableException.class, () -> serialize(strAccessor));
        assertThrows(NotSerializableException.class, () -> serialize(dtAccessor));
    }

    @Test
    void strictFilterRejectsArbitraryUntrustedClasses() throws Exception {
        byte[] gadgetBytes = serialize(new UntrustedGadget("exploit"));
        assertThrows(InvalidClassException.class, () -> deserializeSafe(gadgetBytes));
    }

    @Test
    void strictFilterEnforcesArrayLengthLimit() throws Exception {
        IntColumnVector vec = new IntColumnVector("nums", 100, true);
        for (int i = 0; i < 100; i++) {
            vec.appendInt(i);
        }
        byte[] bytes = serialize(vec);
        ObjectInputFilter tinyArrayFilter = SerializationSecurity.createFilter(16, 1000, 10);
        try (ObjectInputStream ois = SerializationSecurity.createObjectInputStream(
                new ByteArrayInputStream(bytes), tinyArrayFilter)) {
            assertThrows(InvalidClassException.class, ois::readObject);
        }
    }

    @Test
    void readObjectRejectsCorruptedInvariants() throws Exception {
        Categorical corruptedCat = Categorical.of("ok");
        setField(corruptedCat, Categorical.class, "value", null);
        byte[] catBytes = serialize(corruptedCat);
        assertThrows(InvalidObjectException.class, () -> deserializeSafe(catBytes));

        Schema corruptedSchema = Schema.of("id", Schema.INT);
        setField(corruptedSchema, Schema.class, "columns", null);
        byte[] schemaBytes = serialize(corruptedSchema);
        assertThrows(InvalidObjectException.class, () -> deserializeSafe(schemaBytes));

        IntColumnVector corruptedVec = new IntColumnVector("id", 4, true);
        setField(corruptedVec, com.cupoftea.table.vector.ColumnVector.class, "size", -5);
        byte[] vecBytes = serialize(corruptedVec);
        assertThrows(InvalidObjectException.class, () -> deserializeSafe(vecBytes));

        Row corruptedRow = new Row();
        setField(corruptedRow, Row.class, "columnOrder", null);
        byte[] rowBytes = serialize(corruptedRow);
        assertThrows(InvalidObjectException.class, () -> deserializeSafe(rowBytes));
    }

    private static void setField(Object target, Class<?> owner, String fieldName, Object value) throws Exception {
        Field f = owner.getDeclaredField(fieldName);
        f.setAccessible(true);
        f.set(target, value);
    }
}
