package dev.jackteng.figura.service;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.openxml4j.opc.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ImportFilesTest {
    private ImportFiles.Parsed csv(String s){return ImportFiles.parse("input.csv",s.getBytes(StandardCharsets.UTF_8));}
    private byte[] book(java.util.function.Consumer<XSSFWorkbook> edit) throws Exception {
        try(var b=new XSSFWorkbook();var out=new ByteArrayOutputStream()){edit.accept(b);b.write(out);return out.toByteArray();}
    }
    @Test void utf8BomAndRfc4180IncludingEmbeddedNewlinesQuotesAndEmptyCells() {
        var parsed=csv("\ufeffskuCode,note,extra\r\nABC,\"a,b\r\nc\"\"d\",\r\n");
        assertEquals(List.of("skuCode","note","extra"),parsed.headers());assertEquals("a,b\r\nc\"d",parsed.rows().get(0).get("note"));assertEquals("",parsed.rows().get(0).get("extra"));
        assertEquals(64,parsed.sha256().length());assertEquals(parsed.sha256(),csv("\ufeffskuCode,note,extra\r\nABC,\"a,b\r\nc\"\"d\",\r\n").sha256());
    }
    @Test void rejectsMalformedUtf8QuotingHeadersAndColumnMismatch() {
        assertThrows(ResponseStatusException.class,()->ImportFiles.parse("input.csv",new byte[]{(byte)0xff}));
        for(String s:List.of("a\na\"b","a\n\"x\"b","a\n\"x","a,a\nx,y","a\nx,y","a\rx","\na"))assertThrows(ResponseStatusException.class,()->csv(s),s);
    }
    @Test void csvHardLimitsAndExactBoundary() throws Exception {
        assertEquals(5000,csv("a\n"+"x\n".repeat(5000)).rows().size());
        assertThrows(ResponseStatusException.class,()->csv("a\n"+"x\n".repeat(5001)));
        assertEquals(1000,csv("a\n"+"x".repeat(1000)).rows().get(0).get("a").length());
        assertThrows(ResponseStatusException.class,()->csv("a\n"+"x".repeat(1001)));
        assertThrows(ResponseStatusException.class,()->csv(String.join(",",java.util.stream.IntStream.range(0,41).mapToObj(i->"c"+i).toList())+"\nx"));
        assertThrows(ResponseStatusException.class,()->ImportFiles.read(new ByteArrayInputStream(new byte[ImportFiles.MAX_BYTES+1])));
        assertEquals(ImportFiles.MAX_BYTES,ImportFiles.read(new ByteArrayInputStream(new byte[ImportFiles.MAX_BYTES])).length);
        assertThrows(ResponseStatusException.class,()->ImportFiles.parse("input.csv",new byte[ImportFiles.MAX_BYTES+1]));
    }
    @Test void xlsxReadsOnlyFirstSheetWithPlainNumbersAndRowLimit() throws Exception {
        byte[] bytes=book(b->{var s=b.createSheet("a");var h=s.createRow(0);h.createCell(0).setCellValue("skuCode");h.createCell(1).setCellValue("delta");
            var r=s.createRow(1);r.createCell(0).setCellValue("ABC");var n=r.createCell(1);n.setCellValue(1234.0);
            var style=b.createCellStyle();style.setDataFormat(b.createDataFormat().getFormat("#,##0.00"));n.setCellStyle(style);
            var other=b.createSheet("ignored");for(int i=0;i<6000;i++)other.createRow(i).createCell(0).setCellValue("x");});
        var parsed=ImportFiles.parse("a.xlsx",bytes);assertEquals(1,parsed.rows().size());assertEquals("1234",parsed.rows().get(0).get("delta"));
        byte[] big=book(b->{var s=b.createSheet();s.createRow(0).createCell(0).setCellValue("a");for(int i=1;i<=5001;i++)s.createRow(i).createCell(0).setCellValue("x");});
        assertThrows(ResponseStatusException.class,()->ImportFiles.parse("big.xlsx",big));
    }
    @Test void extensionMustMatchContentAndMacrosAreRejected() throws Exception {
        assertThrows(ResponseStatusException.class,()->ImportFiles.parse("file.xlsm","a\nx".getBytes(StandardCharsets.UTF_8)));
        assertThrows(ResponseStatusException.class,()->ImportFiles.parse("file.xlsx","a\nx".getBytes(StandardCharsets.UTF_8)));
        byte[] bytes=book(b->{b.createSheet().createRow(0).createCell(0).setCellValue("a");b.setWorkbookType(org.apache.poi.xssf.usermodel.XSSFWorkbookType.XLSM);});
        assertThrows(ResponseStatusException.class,()->ImportFiles.parse("renamed.xlsx",bytes));
    }
    @Test void xlsxReadsOnlyFirstSheetAndUsesCachedFormulaWithoutEvaluation() throws Exception {
        byte[] bytes=book(b->{var s=b.createSheet();s.createRow(0).createCell(0).setCellValue("priceTwd");var c=s.createRow(1).createCell(0);c.setCellFormula("1+1");c.setCellValue(7);
            b.createSheet().createRow(6000).createCell(45).setCellValue("ignored");});
        assertEquals("7",ImportFiles.parse("file.xlsx",bytes).rows().get(0).get("priceTwd"));
    }
    @Test void xlsxRejectsExternalRelationshipsAndCellRowColumnLimits() throws Exception {
        byte[] external=book(b->{var s=b.createSheet();s.createRow(0).createCell(0).setCellValue("a");s.createRow(1).createCell(0).setCellValue("x");s.getPackagePart().addExternalRelationship("https://example.test", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink");});
        assertThrows(ResponseStatusException.class,()->ImportFiles.parse("file.xlsx",external));
        for(int mode=0;mode<3;mode++) {int m=mode;byte[] bytes=book(b->{var s=b.createSheet();s.createRow(0).createCell(0).setCellValue("a");
            s.createRow(m==0?5001:1).createCell(m==1?40:0).setCellValue(m==2?"x".repeat(1001):"x");});assertThrows(ResponseStatusException.class,()->ImportFiles.parse("file.xlsx",bytes));}
    }
    @Test void compressedExpansionIsBoundedWithoutRelaxingPoiDefaults() throws Exception {
        var out=new ByteArrayOutputStream();try(var zip=new java.util.zip.ZipOutputStream(out)){zip.putNextEntry(new java.util.zip.ZipEntry("huge.xml"));for(int i=0;i<17*1024;i++)zip.write(new byte[1024]);zip.closeEntry();}
        assertThrows(ResponseStatusException.class,()->ImportFiles.parse("file.xlsx",out.toByteArray()));
    }
    @Test void formulasWithoutCachedValuesAreRejectedRatherThanImportedAsZero() throws Exception {
        var bytes=book(b->{var s=b.createSheet();s.createRow(0).createCell(0).setCellValue("a");s.createRow(1).createCell(0).setCellFormula("1+1");});
        assertThrows(ResponseStatusException.class,()->ImportFiles.parse("file.xlsx",bytes));
    }
}
