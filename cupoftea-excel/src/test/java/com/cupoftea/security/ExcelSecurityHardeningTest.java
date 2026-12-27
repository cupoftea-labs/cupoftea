package com.cupoftea.security;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.xml.parsers.SAXParserFactory;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.InputSource;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ImportException;
import com.cupoftea.exporters.ExcelExporter;
import com.cupoftea.exporters.configurations.ExcelExporterConfiguration;
import com.cupoftea.importers.ExcelImporter;
import com.cupoftea.importers.configurations.ExcelImporterConfiguration;
import com.cupoftea.table.DataFrame;
import com.cupoftea.table.vector.IntColumnVector;
import com.cupoftea.table.vector.StringColumnVector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExcelSecurityHardeningTest {

    @Test
    void secureSaxParserFactoryRejectsDoctypeAndXxe() throws Exception {
        SAXParserFactory factory = ExcelImporter.createSecureSaxParserFactory();
        XMLReader reader = factory.newSAXParser().getXMLReader();
        reader.setContentHandler(new DefaultHandler());

        String xxeXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE foo [
                  <!ENTITY xxe SYSTEM "file:///etc/passwd">
                ]>
                <worksheet><sheetData><row><c><v>&xxe;</v></c></row></sheetData></worksheet>
                """;

        InputSource source = new InputSource(new ByteArrayInputStream(xxeXml.getBytes(StandardCharsets.UTF_8)));
        assertThrows(SAXParseException.class, () -> reader.parse(source));
    }

    @Test
    void endToEndXlsxImportRejectsWorksheetWithXxeDoctype(@TempDir Path tempDir) throws Exception {
        File maliciousXlsx = tempDir.resolve("xxe.xlsx").toFile();
        String xxeSheet = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE worksheet [
                  <!ENTITY xxe SYSTEM "file:///etc/passwd">
                ]>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1"><c r="A1" t="inlineStr"><is><t>&xxe;</t></is></c></row>
                  </sheetData>
                </worksheet>
                """;
        writeMinimalXlsx(maliciousXlsx, xxeSheet);

        ExcelImporter importer = new ExcelImporter(new CupOfTea());
        assertThrows(ImportException.class, () -> importer.importFromExcel(maliciousXlsx));
    }

    @Test
    void zipSecureFileRejectsOversizedOrBombEntry(@TempDir Path tempDir) throws Exception {
        File bombXlsx = tempDir.resolve("bomb.xlsx").toFile();
        StringBuilder hugeSheet = new StringBuilder();
        hugeSheet.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
        hugeSheet.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        for (int i = 1; i <= 5000; i++) {
            hugeSheet.append("<row r=\"").append(i).append("\"><c r=\"A").append(i)
                    .append("\" t=\"inlineStr\"><is><t>AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA</t></is></c></row>");
        }
        hugeSheet.append("</sheetData></worksheet>");
        writeMinimalXlsx(bombXlsx, hugeSheet.toString());

        ExcelImporterConfiguration defaultConfig = new ExcelImporterConfiguration();
        assertEquals(ExcelImporterConfiguration.DEFAULT_MAX_ENTRY_SIZE, defaultConfig.getMaxEntrySize());
        assertFalse(defaultConfig.isMaxEntrySizeConfigured());
        assertFalse(defaultConfig.isMinInflateRatioConfigured());

        ExcelImporterConfiguration strictConfig = new ExcelImporterConfiguration()
                .setMinInflateRatio(0.5d)
                .setMaxEntrySize(64 * 1024L);
        try {
            ExcelImporter importer = new ExcelImporter(new CupOfTea());
            assertThrows(ImportException.class, () -> importer.importFromExcel(bombXlsx, strictConfig));
        } finally {
            // Restore Apache POI defaults for subsequent tests
            ExcelImporter.applyZipLimits(new ExcelImporterConfiguration()
                    .setMinInflateRatio(ExcelImporterConfiguration.DEFAULT_MIN_INFLATE_RATIO)
                    .setMaxEntrySize(ExcelImporterConfiguration.DEFAULT_MAX_ENTRY_SIZE));
        }
    }

    @Test
    void formulaSanitizationUsesQuotePrefixStyleWithoutCorruptingValues() throws Exception {
        assertFalse(new ExcelExporterConfiguration().isSanitizeFormulas());

        StringColumnVector textCol = new StringColumnVector("=HDR", 5, true);
        textCol.appendString("=SUM(A1:A2)");
        textCol.appendString("+1+1");
        textCol.appendString("-1+1");
        textCol.appendString("@CMD");
        textCol.appendString("normal");

        IntColumnVector numCol = new IntColumnVector("amount", 5, false);
        numCol.appendInt(-42);
        numCol.appendInt(0);
        numCol.appendInt(10);
        numCol.appendInt(99);
        numCol.appendInt(7);

        CupOfTea cot = new CupOfTea(new DataFrame(List.of(textCol, numCol)));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ExcelExporterConfiguration config = new ExcelExporterConfiguration().setSanitizeFormulas(true);
        new ExcelExporter(cot).exportToExcel(out, config);

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
            Sheet sheet = wb.getSheetAt(0);
            // Header with formula prefix has quotePrefix enabled, value intact
            assertEquals("=HDR", sheet.getRow(0).getCell(0).getStringCellValue());
            assertTrue(sheet.getRow(0).getCell(0).getCellStyle().getQuotePrefixed());
            assertFalse(sheet.getRow(0).getCell(1).getCellStyle().getQuotePrefixed());

            // Formula-prefixed cells have quotePrefix enabled without altering cell text
            assertEquals("=SUM(A1:A2)", sheet.getRow(1).getCell(0).getStringCellValue());
            assertTrue(sheet.getRow(1).getCell(0).getCellStyle().getQuotePrefixed());
            assertEquals("+1+1", sheet.getRow(2).getCell(0).getStringCellValue());
            assertTrue(sheet.getRow(2).getCell(0).getCellStyle().getQuotePrefixed());
            assertEquals("-1+1", sheet.getRow(3).getCell(0).getStringCellValue());
            assertTrue(sheet.getRow(3).getCell(0).getCellStyle().getQuotePrefixed());
            assertEquals("@CMD", sheet.getRow(4).getCell(0).getStringCellValue());
            assertTrue(sheet.getRow(4).getCell(0).getCellStyle().getQuotePrefixed());

            // Normal string and numeric cells remain unaffected
            assertEquals("normal", sheet.getRow(5).getCell(0).getStringCellValue());
            assertFalse(sheet.getRow(5).getCell(0).getCellStyle().getQuotePrefixed());

            Row firstDataRow = sheet.getRow(1);
            assertEquals(-42.0, firstDataRow.getCell(1).getNumericCellValue());
        }
    }

    private static void writeMinimalXlsx(File target, String sheet1Xml) throws Exception {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(target))) {
            addEntry(zos, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                      <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                    </Types>
                    """);
            addEntry(zos, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>
                    """);
            addEntry(zos, "xl/workbook.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                              xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets>
                    </workbook>
                    """);
            addEntry(zos, "xl/_rels/workbook.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                    </Relationships>
                    """);
            addEntry(zos, "xl/worksheets/sheet1.xml", sheet1Xml);
        }
    }

    private static void addEntry(ZipOutputStream zos, String name, String content) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
