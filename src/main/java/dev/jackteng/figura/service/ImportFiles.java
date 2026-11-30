package dev.jackteng.figura.service;

import org.apache.poi.openxml4j.opc.*;
import org.apache.poi.ss.usermodel.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import static dev.jackteng.figura.service.FinanceSupport.fail;

/** Bounded in-memory input. Never evaluates a formula, resolves a link or relaxes POI zip limits. */
public final class ImportFiles {
    public static final int MAX_BYTES=2*1024*1024, MAX_ROWS=5000, MAX_COLUMNS=40, MAX_CELL=1000;
    private ImportFiles() {}
    public record Parsed(String sha256,List<String> headers,List<Map<String,String>> rows) {}
    public static byte[] read(InputStream in) throws IOException {
        byte[] bytes=in.readNBytes(MAX_BYTES+1);if(bytes.length>MAX_BYTES)throw fail(400,"檔案超過 2 MB");return bytes;
    }
    public static Parsed parse(String filename,byte[] bytes) {
        if(bytes==null||bytes.length==0||bytes.length>MAX_BYTES)throw fail(400,"檔案需介於 1 byte 與 2 MB");
        String name=filename==null?"":filename.toLowerCase(Locale.ROOT);
        List<List<String>> table;
        if(name.endsWith(".csv"))table=csv(bytes);
        else if(name.endsWith(".xlsx"))table=xlsx(bytes);
        else throw fail(400,"僅支援 UTF-8 CSV 或無巨集 XLSX");
        if(table.size()<2)throw fail(400,"檔案沒有資料列");
        var headers=table.get(0);var seen=new HashSet<String>();
        for(String h:headers)if(h.isBlank()||!seen.add(h))throw fail(400,"欄名不可空白或重複");
        var rows=new ArrayList<Map<String,String>>();
        for(int i=1;i<table.size();i++) {
            var cells=table.get(i);if(cells.size()!=headers.size())throw fail(400,"第 "+i+" 列欄數與欄名不符");
            var row=new LinkedHashMap<String,String>();for(int c=0;c<headers.size();c++)row.put(headers.get(c),cells.get(c));rows.add(Collections.unmodifiableMap(row));
        }
        return new Parsed(sha(bytes),List.copyOf(headers),List.copyOf(rows));
    }
    public static String sha(byte[] bytes) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(Exception e){throw new IllegalStateException(e);}
    }
    private static void cell(String s) {if(s.length()>MAX_CELL)throw fail(400,"每格最多 1,000 字元");if(s.indexOf('\0')>=0)throw fail(400,"儲存格不可包含 NUL");}
    private static void add(List<List<String>> rows,List<String> row) {
        if(row.size()>MAX_COLUMNS)throw fail(400,"檔案超過 40 欄");if(rows.size()>MAX_ROWS)throw fail(400,"檔案超過 5,000 列");
        row.forEach(ImportFiles::cell);rows.add(List.copyOf(row));
    }
    static List<List<String>> csv(byte[] bytes) {
        String s;
        try{s=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();}
        catch(CharacterCodingException e){throw fail(400,"CSV 必須為 UTF-8");}
        if(s.startsWith("\ufeff"))s=s.substring(1);
        var rows=new ArrayList<List<String>>();var row=new ArrayList<String>();var value=new StringBuilder();
        boolean quoted=false,closed=false,fieldStart=true,ended=false;
        for(int i=0;i<s.length();i++) {
            char c=s.charAt(i);ended=false;
            if(quoted) {
                if(c=='"') {if(i+1<s.length()&&s.charAt(i+1)=='"'){value.append('"');i++;}else {quoted=false;closed=true;}}
                else value.append(c);
            } else if(c==','||c=='\r'||c=='\n') {
                cell(value.toString());row.add(value.toString());value.setLength(0);fieldStart=true;closed=false;
                if(row.size()>MAX_COLUMNS)throw fail(400,"檔案超過 40 欄");
                if(c!=',') {
                    if(c=='\r') {if(i+1>=s.length()||s.charAt(i+1)!='\n')throw fail(400,"CSV 換行格式錯誤");i++;}
                    add(rows,row);row.clear();ended=true;
                }
            } else if(c=='"'&&fieldStart&&!closed) {quoted=true;fieldStart=false;}
            else {if(c=='"'||closed)throw fail(400,"CSV 引號格式錯誤");value.append(c);fieldStart=false;}
            if(value.length()>MAX_CELL)throw fail(400,"每格最多 1,000 字元");
        }
        if(quoted)throw fail(400,"CSV 引號未結束");
        if(!ended) {row.add(value.toString());add(rows,row);}return rows;
    }
    private static List<List<String>> xlsx(byte[] bytes) {
        try {
            // A second hard bound on total inflation, in addition to unchanged POI zip-bomb defaults.
            long total=0;
            try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes))) {
                int entries=0;ZipEntry entry;byte[] buffer=new byte[8192];
                while((entry=zip.getNextEntry())!=null) {
                    if(++entries>1000)throw fail(400,"XLSX 封裝過大");
                    String path=entry.getName().toLowerCase(Locale.ROOT);
                    if(path.contains("vbaproject")||path.contains("externallinks/"))throw fail(400,"不接受巨集或外部連結");
                    long size=0;int n;while((n=zip.read(buffer))!=-1) {size+=n;total+=n;if(size>16*1024*1024L||total>32*1024*1024L)throw fail(400,"XLSX 解壓後過大");}
                }
                if(entries==0)throw fail(400,"XLSX 內容格式錯誤");
            }
            try(var pkg=OPCPackage.open(new ByteArrayInputStream(bytes))) {
                rejectExternal(pkg.getRelationships());
                for(var part:pkg.getParts()) {
                    String type=part.getContentType().toLowerCase(Locale.ROOT);
                    if(type.contains("macroenabled")||type.contains("vba"))throw fail(400,"不接受巨集檔案");
                    if(!part.isRelationshipPart())rejectExternal(part.getRelationships());
                }
                // Streaming SAX read of the FIRST sheet only: other sheets are never parsed, and row/column/cell
                // limits abort while reading instead of after materializing a whole workbook.
                var reader=new org.apache.poi.xssf.eventusermodel.XSSFReader(pkg);
                var sheets=(org.apache.poi.xssf.eventusermodel.XSSFReader.SheetIterator)reader.getSheetsData();
                if(!sheets.hasNext())throw fail(400,"XLSX 沒有工作表");
                var strings=new org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable(pkg,false);
                var out=new ArrayList<List<String>>();
                var handler=new org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler.SheetContentsHandler() {
                    List<String> row;int width=-1,expected=0;
                    public void startRow(int r) {
                        if(r>MAX_ROWS)throw fail(400,"檔案超過 5,000 列");
                        while(expected<r){add(out,blank(width));expected++;}row=new ArrayList<>();
                    }
                    public void endRow(int r) {
                        if(width<0){width=row.size();if(width<1||width>MAX_COLUMNS)throw fail(400,"欄數需介於 1 與 40");}
                        if(row.size()>width)throw fail(400,"第 "+r+" 列欄數與欄名不符");
                        while(row.size()<width)row.add("");add(out,row);expected=r+1;
                    }
                    public void cell(String ref,String value,org.apache.poi.xssf.usermodel.XSSFComment comment) {
                        int col=new org.apache.poi.ss.util.CellReference(ref).getCol();
                        if(col>=MAX_COLUMNS||(width>=0&&col>=width))throw fail(400,"檔案超過 40 欄或欄數與欄名不符");
                        while(row.size()<col)row.add("");
                        String v=value==null?"":value;if(v.startsWith("ERROR:")||v.startsWith("#"))throw fail(400,"不接受錯誤或無快取的儲存格");
                        ImportFiles.cell(v);row.add(v);
                    }
                    List<String> blank(int w){var b=new ArrayList<String>();for(int i=0;i<Math.max(w,0);i++)b.add("");return b;}
                };
                // Plain numbers (no locale grouping or date rendering); formulas yield their cached values only.
                var formatter=new DataFormatter(Locale.ROOT) {
                    @Override public String formatRawCellContents(double value,int index,String format) {return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();}
                };
                try(var sheet=sheets.next()) {
                    var parser=org.apache.poi.util.XMLHelper.newXMLReader();
                    parser.setContentHandler(new org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler(reader.getStylesTable(),null,strings,handler,formatter,false) {
                        // A formula without a cached <v> must be rejected rather than silently imported as blank.
                        boolean formula,value;
                        @Override public void startElement(String uri,String local,String name,org.xml.sax.Attributes attrs) throws org.xml.sax.SAXException {
                            if("c".equals(local)){formula=false;value=false;}else if("f".equals(local))formula=true;else if("v".equals(local))value=true;
                            super.startElement(uri,local,name,attrs);
                        }
                        @Override public void endElement(String uri,String local,String name) throws org.xml.sax.SAXException {
                            if("c".equals(local)&&formula&&!value)throw fail(400,"公式儲存格缺少快取值");
                            super.endElement(uri,local,name);
                        }
                    });
                    parser.parse(new org.xml.sax.InputSource(sheet));
                }
                if(out.isEmpty())throw fail(400,"缺少欄名");return out;
            }
        } catch(org.springframework.web.server.ResponseStatusException e){throw e;}
        catch(Exception e){throw fail(400,"XLSX 格式錯誤、不安全或超過解析限制");}
    }
    private static void rejectExternal(PackageRelationshipCollection relationships) {
        for(var rel:relationships)if(rel.getTargetMode()==TargetMode.EXTERNAL)throw fail(400,"不接受外部連結");
    }
}
