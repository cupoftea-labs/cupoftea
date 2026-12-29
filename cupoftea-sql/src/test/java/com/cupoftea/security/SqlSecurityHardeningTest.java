package com.cupoftea.security;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ExportException;
import com.cupoftea.exceptions.ImportException;
import com.cupoftea.exporters.SqlExporter;
import com.cupoftea.importers.SqlImporter;
import com.cupoftea.sql.SqlTypeMapping;
import com.cupoftea.sql.configurations.SqlExporterConfiguration;
import com.cupoftea.sql.configurations.SqlExporterConfiguration.SaveMode;
import com.cupoftea.table.DataFrame;
import com.cupoftea.table.vector.IntColumnVector;
import com.cupoftea.table.vector.StringColumnVector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlSecurityHardeningTest {

    private static Connection untouchedConnection() {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    throw new AssertionError("Connection should not be touched, called: " + method.getName());
                }
        );
    }

    @Test
    void acceptsValidTableIdentifiersIncludingUnicodeAndDialectQuoting() {
        assertEquals("users", SqlTypeMapping.validateTableIdentifier("users"));
        assertEquals("public.users", SqlTypeMapping.validateTableIdentifier("  public.users  "));
        assertEquals("cat.schema.tbl_1", SqlTypeMapping.validateTableIdentifier("cat.schema.tbl_1"));
        assertEquals("tabela_ção", SqlTypeMapping.validateTableIdentifier("tabela_ção"));
        assertEquals("#temp_orders", SqlTypeMapping.validateTableIdentifier("#temp_orders"));
        assertEquals("##global_temp", SqlTypeMapping.validateTableIdentifier("##global_temp"));
        assertEquals("\"my-table\"", SqlTypeMapping.validateTableIdentifier("\"my-table\""));
        assertEquals("\"public\".\"a\"\"b\"", SqlTypeMapping.validateTableIdentifier("\"public\".\"a\"\"b\""));
        assertEquals("`my_schema`.`my_table`", SqlTypeMapping.validateTableIdentifier("`my_schema`.`my_table`"));
        assertEquals("[dbo].[My Table]", SqlTypeMapping.validateTableIdentifier("[dbo].[My Table]"));
    }

    @Test
    void rejectsUnsafeTableIdentifiers() {
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier(null));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("   "));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("users; DROP TABLE users--"));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("users WHERE 1=1"));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("users/*comment*/"));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("users."));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("a'b"));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("\"\""));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("\"unclosed"));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("[unclosed"));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("`unclosed"));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("[a; DROP TABLE x]"));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("`a--comment`"));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("\"a/*comment*/\""));
        assertThrows(IllegalArgumentException.class, () -> SqlTypeMapping.validateTableIdentifier("\"line1\nline2\""));
    }

    @Test
    void importerRejectsMaliciousTableNameBeforeTouchingConnection() {
        Connection conn = untouchedConnection();
        SqlImporter importer = new SqlImporter(new CupOfTea());

        assertThrows(ImportException.class, () -> importer.importFromTable(conn, "users; DROP TABLE users"));
    }

    @Test
    void exporterRejectsMaliciousTableNameBeforeTouchingConnection() {
        Connection conn = untouchedConnection();
        IntColumnVector col = new IntColumnVector("id", 1, false);
        col.appendInt(1);
        CupOfTea cot = new CupOfTea(new DataFrame(List.of(col)));
        SqlExporter exporter = new SqlExporter(cot);

        assertThrows(ExportException.class, () -> exporter.exportToTable(conn, "users; DROP TABLE users"));
    }

    @Test
    void exporterSafelyQuotesMaliciousColumnNamesPreventingSqlInjection() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:sec_col_test;DB_CLOSE_DELAY=-1")) {
            try (Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE victim (id INT)");
                st.execute("INSERT INTO victim VALUES (42)");
            }

            String maliciousCol = "a) VALUES (1); DROP TABLE victim; --";
            StringColumnVector col = new StringColumnVector(maliciousCol, 1, true);
            col.appendString("safe_value");
            CupOfTea cot = new CupOfTea(new DataFrame(List.of(col)));

            new SqlExporter(cot).exportToTable(conn, "target_table");

            // Victim table must still exist and retain its row
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT id FROM victim")) {
                assertTrue(rs.next());
                assertEquals(42, rs.getInt(1));
            }

            // Target table should contain the single row under the quoted column name
            CupOfTea loaded = CupOfTea.read().sqlTable(conn, "target_table");
            assertEquals(1, loaded.size());
            assertEquals("safe_value", loaded.getRow(0).get(maliciousCol));

            try (Statement st = conn.createStatement()) {
                st.execute("DROP ALL OBJECTS");
            }
        }
    }

    @Test
    void quotedTableNameSupportsAppendAndOverwriteAndReservedColumnsRoundTrip() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:sec_quoted_tbl;DB_CLOSE_DELAY=-1")) {
            IntColumnVector orderCol = new IntColumnVector("order", 1, false);
            orderCol.appendInt(10);
            StringColumnVector selectCol = new StringColumnVector("select", 1, true);
            selectCol.appendString("alpha");
            StringColumnVector paddedCol = new StringColumnVector(" padded ", 1, true);
            paddedCol.appendString("beta");

            CupOfTea cot = new CupOfTea(new DataFrame(List.of(orderCol, selectCol, paddedCol)));
            SqlExporter exporter = new SqlExporter(cot);

            // Create quoted table with reserved & padded column names
            exporter.exportToTable(conn, "\"my-table\"");

            // APPEND should find the existing quoted table instead of failing with already exists
            exporter.exportToTable(conn, "\"my-table\"", new SqlExporterConfiguration().setSaveMode(SaveMode.APPEND));
            CupOfTea appended = CupOfTea.read().sqlTable(conn, "\"my-table\"");
            assertEquals(2, appended.size());
            assertEquals(10, appended.getRow(0).get("order"));
            assertEquals("alpha", appended.getRow(0).get("select"));
            assertEquals("beta", appended.getRow(0).get(" padded "));

            // OVERWRITE should clear and reinsert into the existing quoted table
            exporter.exportToTable(conn, "\"my-table\"", new SqlExporterConfiguration().setSaveMode(SaveMode.OVERWRITE));
            CupOfTea overwritten = CupOfTea.read().sqlTable(conn, "\"my-table\"");
            assertEquals(1, overwritten.size());

            try (Statement st = conn.createStatement()) {
                st.execute("DROP ALL OBJECTS");
            }
        }
    }

    @Test
    void sanitizesCredentialsFromSqlErrorMessages() {
        String raw = "Connection failed for jdbc:postgresql://admin:s3cr3t@db.local:5432/app?password=myPassword123&token=abcXYZ";
        String sanitized = SqlTypeMapping.sanitizeSqlErrorMessage(raw);
        assertFalse(sanitized.contains("s3cr3t"));
        assertFalse(sanitized.contains("myPassword123"));
        assertFalse(sanitized.contains("abcXYZ"));
        assertTrue(sanitized.contains("jdbc:postgresql://admin:***@db.local:5432/app"));
        assertTrue(sanitized.contains("password=***"));
        assertTrue(sanitized.contains("token=***"));

        String extended = "jdbc:oracle:thin:scott/tiger@//db:1521/orcl password=\"quoted secret\" Bearer jwt.token.sig\r\nFAKE";
        String sanitizedExtended = SqlTypeMapping.sanitizeSqlErrorMessage(extended);
        assertFalse(sanitizedExtended.contains("tiger"));
        assertFalse(sanitizedExtended.contains("quoted secret"));
        assertFalse(sanitizedExtended.contains("jwt.token.sig"));
        assertFalse(sanitizedExtended.contains("\n"));
        assertTrue(sanitizedExtended.contains("Bearer ***"));
    }
}
