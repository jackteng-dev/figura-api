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
    private ObjectNode sparseFile(int accessorCount,int count)throws Exception {
        var root=(ObjectNode)new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"asset\":{\"version\":\"2.0\"}}");
        root.putArray("buffers").addObject().put("byteLength",count*5);
        var views=root.putArray("bufferViews");views.addObject().put("buffer",0).put("byteLength",count*4);views.addObject().put("buffer",0).put("byteOffset",count*4).put("byteLength",count);
        var a=new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("componentType",5121).put("type","SCALAR").put("count",count);
        var sparse=a.putObject("sparse");sparse.put("count",count);sparse.putObject("indices").put("bufferView",0).put("componentType",5125);sparse.putObject("values").put("bufferView",1);
        var accessors=root.putArray("accessors");for(int i=0;i<accessorCount;i++)accessors.add(a);
        return root;
    }
    @Test void fourThousandAccessorsSharingMillionIndicesAreRejectedBeforeScanning()throws Exception {
        int count=1000000;byte[] bin=new byte[count*5];var b=ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN);for(int i=0;i<count;i++)b.putInt(i);
        byte[] attack=glb(sparseFile(4000,count),bin);assertTrue(attack.length<6*1048576);
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(5),()->bad(attack));
        // Isolate the sparse budget from the separate decoded-byte budget (only 3 MiB decoded).
        assertEquals(new GlbValidator.Counts(0,0,0),validator.validate(glb(sparseFile(2,count),bin),LIMIT));
        bad(glb(sparseFile(3,count),bin));
    }
    @Test void everyAccessorIncludingUnusedAndZeroInitializedHasPerAccessorAndWholeFileBudget()throws Exception {
        var json=new com.fasterxml.jackson.databind.ObjectMapper();
        var root=json.createObjectNode();root.putObject("asset").put("version","2.0");var accessors=root.putArray("accessors");
        var a=accessors.addObject().put("componentType",5121).put("type","SCALAR").put("count",32*1048576);
        assertEquals(new GlbValidator.Counts(0,0,0),validator.validate(glb(root,null),LIMIT));
        a.put("count",32*1048576+1);bad(glb(root,null));a.put("count",32*1048576);
        accessors.add(a.deepCopy());assertEquals(0,validator.validate(glb(root,null),LIMIT).vertices());
        accessors.addObject().put("componentType",5121).put("type","SCALAR").put("count",1);bad(glb(root,null));
        // Decoded components, rather than only count, are charged (including matrices).
        for(String type:List.of("VEC3","MAT4")){accessors.removeAll();accessors.addObject().put("componentType",5126).put("type",type).put("count",3000000);bad(glb(root,null));}
    }
    @Test void sparseMorphTargetsMustFitDecodedBudgetAndMatchBasePositionCount()throws Exception {
        for(int count:List.of(100000000,4,3)){
            byte[] image=png(1,1);var root=json(image.length);var a=root.withArray("accessors").addObject().put("componentType",5126).put("type","VEC3").put("count",count);
            var sparse=a.putObject("sparse");sparse.put("count",1);sparse.putObject("indices").put("bufferView",0).put("componentType",5121);sparse.putObject("values").put("bufferView",0);
            ((ObjectNode)root.path("meshes").get(0).path("primitives").get(0)).putArray("targets").addObject().put("POSITION",1);
            byte[] bytes=glb(root,bin(image));if(count==3)assertEquals(3,validator.validate(bytes,LIMIT).vertices());else bad(bytes);
        }
        tamper(r->((ObjectNode)r.path("meshes").get(0).path("primitives").get(0)).putArray("targets").addObject().put("NORMAL",99));
    }
    @Test void animationAndSkinAccessorsAreBudgetedAndReferencesAndTypesAreValidated()throws Exception {
        for(String use:List.of("input","output","inverseBindMatrices")){
            tamper(root->{root.withArray("accessors").addObject().put("componentType",5126).put("type",use.equals("inverseBindMatrices")?"MAT4":"SCALAR").put("count",100000000);
                if(use.equals("inverseBindMatrices"))root.putArray("skins").addObject().put("inverseBindMatrices",1).putArray("joints").add(0);
                else root.putArray("animations").addObject().putArray("samplers").addObject().put("input",use.equals("input")?1:0).put("output",use.equals("output")?1:0);
            });
        }
        byte[] image=png(1,1);var root=json(image.length);
        root.withArray("accessors").addObject().put("componentType",5126).put("type","SCALAR").put("count",3);
        var animation=root.putArray("animations").addObject();var sampler=animation.putArray("samplers").addObject().put("input",1).put("output",0);
        animation.putArray("channels").addObject().put("sampler",0).putObject("target").put("node",0).put("path","translation");
        root.withArray("accessors").addObject().put("componentType",5126).put("type","MAT4").put("count",1);
        var skin=root.putArray("skins").addObject().put("inverseBindMatrices",2);skin.putArray("joints").add(0);
        assertEquals(3,validator.validate(glb(root,bin(image)),LIMIT).vertices());
        sampler.put("input",99);bad(glb(root,bin(image)));sampler.put("input",1).put("output",99);bad(glb(root,bin(image)));sampler.put("output",0);
        sampler.put("interpolation","CUBICSPLINE");bad(glb(root,bin(image)));sampler.remove("interpolation");
        skin.put("inverseBindMatrices",0);bad(glb(root,bin(image)));skin.put("inverseBindMatrices",99);bad(glb(root,bin(image)));
    }
}
