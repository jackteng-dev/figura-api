package dev.jackteng.figura.service;

import java.nio.*;

public final class AiVectors {
    private AiVectors(){}
    public static byte[] encode(float[] vector){
        if(vector==null||vector.length<1||vector.length>16384)throw new IllegalArgumentException("Invalid vector");
        var bytes=ByteBuffer.allocate(vector.length*4).order(ByteOrder.LITTLE_ENDIAN);double norm=0;
        for(float v:vector){if(!Float.isFinite(v))throw new IllegalArgumentException("Invalid vector");norm+=(double)v*v;bytes.putFloat(v);}
        if(norm==0)throw new IllegalArgumentException("Invalid vector");return bytes.array();
    }
    public static float[] decode(byte[] bytes){
        if(bytes==null||bytes.length==0||bytes.length%4!=0||bytes.length>65536)throw new IllegalArgumentException("Invalid vector");
        var buffer=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);float[] result=new float[bytes.length/4];for(int i=0;i<result.length;i++)result[i]=buffer.getFloat();encode(result);return result;
    }
    public static double cosine(float[] a,float[] b){
        if(a.length!=b.length)return -1;double dot=0,aa=0,bb=0;
        for(int i=0;i<a.length;i++){if(!Float.isFinite(a[i])||!Float.isFinite(b[i]))return -1;dot+=(double)a[i]*b[i];aa+=(double)a[i]*a[i];bb+=(double)b[i]*b[i];}
        return aa==0||bb==0?-1:Math.max(-1,Math.min(1,dot/Math.sqrt(aa*bb)));
    }
}
