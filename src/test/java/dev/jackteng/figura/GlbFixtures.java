package dev.jackteng.figura;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Synthetic triangle and embedded texture; never downloads or loads a real model. */
public final class GlbFixtures {
    private static final ObjectMapper JSON=new ObjectMapper();
    private GlbFixtures() {}
    public static byte[] png(int width,int height)throws Exception {
        var out=new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB),"png",out);
        return out.toByteArray();
    }
    public static ObjectNode json(int imageLength) throws Exception {
        return (ObjectNode)JSON.readTree("""
            {"asset":{"version":"2.0"},"buffers":[{"byteLength":%d}],
             "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36},
                            {"buffer":0,"byteOffset":36,"byteLength":%d}],
             "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
             "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
             "nodes":[{"mesh":0}],"scenes":[{"nodes":[0]}],"scene":0,
             "images":[{"bufferView":1,"mimeType":"image/png"}]}
            """.formatted(36+imageLength,imageLength));
    }
    public static byte[] bin(byte[] image) {
        byte[] bin=new byte[36+image.length];
        ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN).putFloat(0).putFloat(0).putFloat(0)
            .putFloat(1).putFloat(0).putFloat(0).putFloat(0).putFloat(1).putFloat(0);
        System.arraycopy(image,0,bin,36,image.length);return bin;
    }
    public static byte[] glb(ObjectNode root,byte[] bin)throws Exception {return glb(JSON.writeValueAsString(root),bin);}
    public static byte[] glb(String json,byte[] bin) {
        byte[] raw=json.getBytes(StandardCharsets.UTF_8);
        int jsonSize=(raw.length+3)/4*4,binSize=bin==null?0:(bin.length+3)/4*4;
        var b=ByteBuffer.allocate(20+jsonSize+(bin==null?0:8+binSize)).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46546c67).putInt(2).putInt(b.capacity()).putInt(jsonSize).putInt(0x4e4f534a).put(raw);
        while(b.position()<20+jsonSize)b.put((byte)' ');
        if(bin!=null){b.putInt(binSize).putInt(0x004e4942).put(bin);}
        return b.array();
    }
    public static byte[] minimal()throws Exception {byte[] image=png(2,2);return glb(json(image.length),bin(image));}
    public static byte[] editInt(byte[] bytes,int offset,int value){var copy=Arrays.copyOf(bytes,bytes.length);ByteBuffer.wrap(copy).order(ByteOrder.LITTLE_ENDIAN).putInt(offset,value);return copy;}
}
