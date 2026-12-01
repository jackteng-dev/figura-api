package dev.jackteng.figura.service;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.nio.*;
import java.util.*;

/** Bounded, header-only glTF 2 binary validation. No network, native codecs, or pixel decoding. */
@Component
public class GlbValidator {
    public record Counts(int triangles,int vertices,int images) {}
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Set<String> EXTENSIONS=Set.of("KHR_materials_anisotropy","KHR_materials_clearcoat",
        "KHR_materials_diffuse_transmission","KHR_materials_dispersion","KHR_materials_emissive_strength",
        "KHR_materials_ior","KHR_materials_iridescence","KHR_materials_pbrSpecularGlossiness",
        "KHR_materials_sheen","KHR_materials_specular","KHR_materials_transmission","KHR_materials_unlit",
        "KHR_materials_variants","KHR_materials_volume","KHR_texture_transform","KHR_mesh_quantization");
    private final ImageDecoder images;
    public GlbValidator(ImageDecoder images){this.images=images;}
    private static void check(boolean ok){if(!ok)throw new IllegalArgumentException();}
    private static long number(JsonNode n){check(n!=null&&n.isIntegralNumber()&&n.canConvertToLong());long v=n.longValue();check(v>=0&&v<=Integer.MAX_VALUE);return v;}
    private static long num(JsonNode n,String k,long fallback){return n.has(k)?number(n.get(k)):fallback;}
    private static JsonNode array(JsonNode root,String name,int max){var n=root.path(name);if(n.isMissingNode())return JSON.createArrayNode();check(n.isArray()&&n.size()<=max);return n;}
    private static JsonNode ref(JsonNode a,JsonNode n){long i=number(n);check(i<a.size());return a.get((int)i);}
    private static int component(JsonNode a){return switch((int)number(a.get("componentType"))){case 5120,5121->1;case 5122,5123->2;case 5125,5126->4;default->throw new IllegalArgumentException();};}
    private static int element(JsonNode a,int c){String type=a.path("type").asText();return switch(type){case "SCALAR"->c;case "VEC2"->2*c;case "VEC3"->3*c;case "VEC4"->4*c;case "MAT2"->2*((2*c+3)/4*4);case "MAT3"->3*((3*c+3)/4*4);case "MAT4"->16*c;default->throw new IllegalArgumentException();};}
    private static void range(long offset,long count,long stride,long size,long length){check(count>0&&offset<=length&&size<=length-offset&&(count-1)*stride<=length-offset-size);}
    private static void extensions(JsonNode n,Set<String> used){
        if(n.isObject()){
            if(n.has("extensions")){check(n.get("extensions").isObject());n.get("extensions").fieldNames().forEachRemaining(k->check(EXTENSIONS.contains(k)&&used.contains(k)));}
            n.elements().forEachRemaining(v->extensions(v,used));
        }else if(n.isArray())n.forEach(v->extensions(v,used));
    }
    public Counts validate(byte[] bytes,long maxBytes){
        try{return parse(bytes,maxBytes);}catch(Exception e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"GLB 格式、資源、尺寸或複雜度不符合限制");}
    }
    private Counts parse(byte[] bytes,long max)throws Exception{
        check(bytes!=null&&bytes.length>=20&&bytes.length<=max);
        var b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        check(b.getInt()==0x46546c67&&b.getInt()==2&&Integer.toUnsignedLong(b.getInt())==bytes.length);
        JsonNode root=null;byte[] bin=null;int chunks=0;
        while(b.hasRemaining()){
            check(b.remaining()>=8);long length=Integer.toUnsignedLong(b.getInt());int type=b.getInt();
            check(length%4==0&&length<=b.remaining());int len=(int)length;
            if(chunks++==0){check(type==0x4e4f534a&&len>0&&len<=1048576);byte[] json=new byte[len];b.get(json);
                String utf8=java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(json)).toString();root=JSON.readTree(utf8);check(root!=null&&root.isObject());}
            else{check(type==0x004e4942&&bin==null);bin=new byte[len];b.get(bin);}
        }
        check(root!=null&&"2.0".equals(root.path("asset").path("version").asText()));
        Set<String> used=new HashSet<>();for(var x:array(root,"extensionsUsed",100)){check(x.isTextual()&&EXTENSIONS.contains(x.textValue()));check(used.add(x.textValue()));}
        for(var x:array(root,"extensionsRequired",100))check(x.isTextual()&&used.contains(x.textValue())&&EXTENSIONS.contains(x.textValue()));
        extensions(root,used);
        array(root,"nodes",2000);var meshes=array(root,"meshes",500);array(root,"materials",200);var textures=array(root,"images",16);array(root,"animations",50);
        var buffers=array(root,"buffers",1);long bufferLength=0;
        for(var buffer:buffers){check(buffer.isObject()&&!buffer.has("uri"));bufferLength=number(buffer.get("byteLength"));check(bin!=null&&bufferLength<=bin.length&&bin.length-bufferLength<=3);}
        check(bin==null||buffers.size()==1);
        var views=array(root,"bufferViews",100000);var accessors=array(root,"accessors",100000);
        for(var v:views){check(number(v.get("buffer"))==0&&buffers.size()==1);long off=num(v,"byteOffset",0),len=number(v.get("byteLength"));check(len>0&&off<=bufferLength&&len<=bufferLength-off);if(v.has("byteStride")){long stride=number(v.get("byteStride"));check(stride>=4&&stride<=252&&stride%4==0);}}
        for(var a:accessors){int c=component(a),size=element(a,c);long count=number(a.get("count"));check(count>0);long off=num(a,"byteOffset",0);check(off%c==0);
            if(a.has("bufferView")){var v=ref(views,a.get("bufferView"));long stride=num(v,"byteStride",size);check(stride>=size&&stride%c==0&&(num(v,"byteOffset",0)+off)%c==0);range(off,count,stride,size,number(v.get("byteLength")));}else check(off==0&&a.has("sparse"));
            if(a.has("sparse")){var s=a.get("sparse");long sc=number(s.get("count"));check(sc>0&&sc<=count);var idx=s.path("indices");var val=s.path("values");int ic=component(idx);check(Set.of(5121,5123,5125).contains((int)number(idx.get("componentType"))));var iv=ref(views,idx.get("bufferView"));var vv=ref(views,val.get("bufferView"));check(!iv.has("byteStride")&&!vv.has("byteStride"));long io=num(idx,"byteOffset",0),vo=num(val,"byteOffset",0);check((num(iv,"byteOffset",0)+io)%ic==0&&(num(vv,"byteOffset",0)+vo)%c==0);range(io,sc,ic,ic,number(iv.get("byteLength")));range(vo,sc,size,size,number(vv.get("byteLength")));long previous=-1;var data=ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN);for(int i=0;i<sc;i++){int p=(int)(num(iv,"byteOffset",0)+io+i*ic);long index=ic==1?Byte.toUnsignedInt(data.get(p)):ic==2?Short.toUnsignedInt(data.getShort(p)):Integer.toUnsignedLong(data.getInt(p));check(index>previous&&index<count);previous=index;}}
        }
        long vertices=0,triangles=0;
        for(var mesh:meshes){var primitives=array(mesh,"primitives",100000);check(!primitives.isEmpty());for(var p:primitives){check(p.path("attributes").isObject());var position=ref(accessors,p.path("attributes").get("POSITION"));check("VEC3".equals(position.path("type").asText()));long vc=number(position.get("count"));vertices+=vc;
            var it=p.path("attributes").elements();while(it.hasNext())check(number(ref(accessors,it.next()).get("count"))==vc);
            long count=vc;if(p.has("indices")){var a=ref(accessors,p.get("indices"));check("SCALAR".equals(a.path("type").asText())&&Set.of(5121,5123,5125).contains((int)number(a.get("componentType"))));count=number(a.get("count"));}
            int mode=(int)num(p,"mode",4);check(mode<=6);if(mode==4){check(count%3==0);triangles+=count/3;}else if(mode==5||mode==6)triangles+=Math.max(0,count-2);
            check(vertices<=1000000&&triangles<=500000);
        }}
        for(var image:textures){check(image.isObject()&&!image.has("uri"));String mime=image.path("mimeType").asText();check(Set.of("image/png","image/jpeg").contains(mime));var v=ref(views,image.get("bufferView"));check(!v.has("byteStride"));int off=(int)num(v,"byteOffset",0),len=(int)number(v.get("byteLength"));images.validateHeader(bin,off,len,mime);}
        return new Counts((int)triangles,(int)vertices,textures.size());
    }
}
