package dev.jackteng.figura.service;

import dev.jackteng.figura.GlbFixtures;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.nio.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static dev.jackteng.figura.GlbFixtures.*;

class GlbValidatorTest {
    private final GlbValidator validator=new GlbValidator(new ImageDecoder());
    private static final long LIMIT=15728640;
    private void bad(byte[] bytes){var error=assertThrows(ResponseStatusException.class,()->validator.validate(bytes,LIMIT));assertEquals(400,error.getStatusCode().value());assertEquals("GLB 格式、資源、尺寸或複雜度不符合限制",error.getReason());}
    private void tamper(java.util.function.Consumer<ObjectNode> change)throws Exception {var image=png(2,2);var root=json(image.length);change.accept(root);bad(glb(root,bin(image)));}
    @Test void minimalTriangleWithEmbeddedPngReturnsCounts()throws Exception {
        assertEquals(new GlbValidator.Counts(1,3,1),validator.validate(minimal(),LIMIT));
        assertEquals(new GlbValidator.Counts(0,0,0),validator.validate(glb("{\"asset\":{\"version\":\"2.0\"}}",null),LIMIT));
    }
    @Test void embeddedJpegIsAcceptedButJpegMasqueradingAsPngIsRejected()throws Exception {
        var out=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2,3,1),"jpeg",out);
        var bytes=out.toByteArray();var root=json(bytes.length);((ObjectNode)root.path("images").get(0)).put("mimeType","image/jpeg");
        assertEquals(1,validator.validate(glb(root,bin(bytes)),LIMIT).images());
        ((ObjectNode)root.path("images").get(0)).put("mimeType","image/png");bad(glb(root,bin(bytes)));
        tamper(r->((ObjectNode)r.path("images").get(0)).put("mimeType","image/jpeg"));
    }
    @Test void externalAndDataUrisAreAlwaysRejectedEvenWithEmbeddedData()throws Exception {
        for(String key:List.of("buffers","images"))for(String uri:List.of("https://example.test/asset","../secret","data:image/png;base64,AAAA",""))
            tamper(r->((ObjectNode)r.path(key).get(0)).put("uri",uri));
    }
    @Test void magicVersionLengthAndFourByteChunkAlignmentAreChecked()throws Exception {
        var valid=minimal();for(int[] pair:List.of(new int[]{0,0},new int[]{4,1},new int[]{8,valid.length+4},new int[]{8,valid.length-4},new int[]{12,3},new int[]{12,Integer.MAX_VALUE},new int[]{16,0x004e4942}))bad(editInt(valid,pair[0],pair[1]));
        bad(new byte[0]);bad(Arrays.copyOf(valid,valid.length-1));bad(Arrays.copyOf(valid,valid.length+1));
    }
    @Test void duplicateBinUnknownChunkAndMissingBufferDataAreRejected()throws Exception {
        var valid=minimal();var b=ByteBuffer.allocate(valid.length+8).order(ByteOrder.LITTLE_ENDIAN);b.put(valid).putInt(0).putInt(0x004e4942).putInt(8,b.capacity());bad(b.array());
        int binHeader=20+ByteBuffer.wrap(valid).order(ByteOrder.LITTLE_ENDIAN).getInt(12);bad(editInt(valid,binHeader+4,123));
        bad(glb("{\"asset\":{\"version\":\"2.0\"},\"buffers\":[{\"byteLength\":1}]}",null));
        tamper(r->((ObjectNode)r.path("buffers").get(0)).put("byteLength",Integer.MAX_VALUE));
    }
    @Test void jsonIsStrictAndBoundedAndFileLimitIsInclusive()throws Exception {
        for(String raw:List.of("{\"asset\":{\"version\":\"2.0\",\"version\":\"2.0\"}}","{} {}","[]","null","{broken}","{\"asset\":{\"version\":\"1.0\"}}"))bad(glb(raw,null));
        bad(glb(" ".repeat(1048577),null));byte[] valid=minimal();assertEquals(1,validator.validate(valid,valid.length).triangles());assertThrows(ResponseStatusException.class,()->validator.validate(valid,valid.length-1));bad(new byte[(int)LIMIT+1]);
        byte[] malformed=minimal();malformed[22]=(byte)0xff;bad(malformed);
        byte[] utf16="{\"asset\":{\"version\":\"2.0\"}}".getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        var b=ByteBuffer.allocate(20+utf16.length).order(ByteOrder.LITTLE_ENDIAN);b.putInt(0x46546c67).putInt(2).putInt(b.capacity()).putInt(utf16.length).putInt(0x4e4f534a).put(utf16);bad(b.array());
    }
    @Test void onlyOfficialMaterialAndSupportedTextureAndQuantizationExtensionsAreAccepted()throws Exception {
        for(String extension:List.of("KHR_draco_mesh_compression","EXT_meshopt_compression","KHR_texture_basisu","KHR_materials_fake")){
            tamper(r->r.putArray("extensionsUsed").add(extension));tamper(r->r.putArray("extensionsRequired").add(extension));
            tamper(r->((ObjectNode)r.path("bufferViews").get(0)).putObject("extensions").putObject(extension));
        }
        for(String extension:List.of("KHR_materials_unlit","KHR_materials_variants","KHR_texture_transform","KHR_mesh_quantization")){
            byte[] image=png(1,1);var root=json(image.length);root.putArray("extensionsUsed").add(extension);root.putArray("extensionsRequired").add(extension);root.putObject("extensions").putObject(extension);
            assertEquals(1,validator.validate(glb(root,bin(image)),LIMIT).triangles());
        }
        tamper(r->r.putArray("extensionsRequired").add("KHR_materials_unlit"));
    }
    @Test void everyObjectCountBudgetIsEnforced()throws Exception {
        for(var limit:Map.of("nodes",2000,"meshes",500,"materials",200,"images",16,"animations",50).entrySet())
            tamper(r->{var a=r.putArray(limit.getKey());for(int i=0;i<=limit.getValue();i++)a.addObject();});
    }
    @Test void bufferViewsAndAccessorsRejectOverflowNegativeAndFractionalValues()throws Exception {
        for(String field:List.of("byteOffset","byteLength","buffer"))for(long value:List.of(-1L,(long)Integer.MAX_VALUE,Long.MAX_VALUE))tamper(r->((ObjectNode)r.path("bufferViews").get(0)).put(field,value));
        tamper(r->((ObjectNode)r.path("bufferViews").get(0)).put("byteLength",36.5));
        for(String field:List.of("byteOffset","count","bufferView"))tamper(r->((ObjectNode)r.path("accessors").get(0)).put(field,Integer.MAX_VALUE));
        for(int stride:List.of(1,3,8,253))tamper(r->((ObjectNode)r.path("bufferViews").get(0)).put("byteStride",stride));
        tamper(r->((ObjectNode)r.path("accessors").get(0)).put("byteOffset",2));
        tamper(r->((ObjectNode)r.path("accessors").get(0)).put("componentType",999));
        tamper(r->((ObjectNode)r.path("accessors").get(0)).put("type","VEC5"));
    }
    @Test void vertexAndIndexedTriangleBudgetsCannotBeBypassedWithSmallBuffers()throws Exception {
        // Reuse the same real accessor: counts are summed across mesh primitives.
        byte[] image=png(1,1);var root=json(image.length);var primitives=(com.fasterxml.jackson.databind.node.ArrayNode)root.path("meshes").get(0).path("primitives");
        var p=primitives.get(0).deepCopy();for(int i=1;i<500;i++)primitives.add(p.deepCopy());
        // Sparse positions can represent many vertices without allocating their full zero-filled buffer.
        var a=(ObjectNode)root.path("accessors").get(0);a.remove("bufferView");a.put("count",3000);var sparse=a.putObject("sparse");sparse.put("count",1);sparse.putObject("indices").put("bufferView",0).put("componentType",5121);sparse.putObject("values").put("bufferView",0);
        bad(glb(root,bin(image)));
        // Indexed primitives: triangle budget is based on index count, not only POSITION count.
        root=json(image.length);var index=root.withArray("accessors").addObject();index.put("componentType",5121).put("type","SCALAR").put("count",1500003);
        sparse=index.putObject("sparse");sparse.put("count",1);sparse.putObject("indices").put("bufferView",0).put("componentType",5121);sparse.putObject("values").put("bufferView",0);
        ((ObjectNode)root.path("meshes").get(0).path("primitives").get(0)).put("indices",1);bad(glb(root,bin(image)));
    }
    @Test void stripFanAndIndexedCountsAreCalculated()throws Exception {
        for(int mode:List.of(4,5,6)){
            var image=png(1,1);var root=json(image.length);((ObjectNode)root.path("meshes").get(0).path("primitives").get(0)).put("mode",mode);
            assertEquals(1,validator.validate(glb(root,bin(image)),LIMIT).triangles());
        }
        tamper(r->((ObjectNode)r.path("meshes").get(0).path("primitives").get(0)).put("mode",7));
        tamper(r->((ObjectNode)r.path("meshes").get(0).path("primitives").get(0)).put("indices",99));
    }
    @Test void imageHeadersEnforceMimeAndDimensionsWithoutReencoding()throws Exception {
        for(byte[] image:List.of(png(4097,1),png(4001,4000),new byte[]{1,2,3,4}))bad(glb(json(image.length),bin(image)));
        tamper(r->((ObjectNode)r.path("images").get(0)).put("mimeType","image/webp"));
        tamper(r->((ObjectNode)r.path("images").get(0)).put("bufferView",99));
        tamper(r->((ObjectNode)r.path("images").get(0)).remove("bufferView"));
    }
    @Test void sparseAccessorBoundsAndMatrixColumnPaddingAreChecked()throws Exception {
        tamper(r->{var a=(ObjectNode)r.path("accessors").get(0);var s=a.putObject("sparse");s.put("count",4);s.putObject("indices").put("bufferView",0).put("componentType",5121);s.putObject("values").put("bufferView",0);});
        // A byte MAT3 requires 12 bytes per element, not 9.
        tamper(r->{var a=r.withArray("accessors").addObject();a.put("bufferView",0).put("componentType",5121).put("type","MAT3").put("count",4);});
    }
}
