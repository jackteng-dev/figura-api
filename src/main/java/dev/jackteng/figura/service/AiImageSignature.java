package dev.jackteng.figura.service;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import javax.imageio.ImageIO;
import java.nio.*;

/** v1: white alpha composite, 9x8 nearest-neighbour luminance dHash and normalized RGB 4x4x4. */
public record AiImageSignature(long dhash,float[] histogram) {
    public static final int VERSION=1;
    public static AiImageSignature of(byte[] bytes) {
        try(var stream=new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers=ImageIO.getImageReaders(stream);if(!readers.hasNext())throw new IllegalArgumentException();var reader=readers.next();
            // Own the stream lifecycle. ImageIO.read(stream) closes it on success and a second close throws.
            try {reader.setInput(stream);String format=reader.getFormatName().toLowerCase(java.util.Locale.ROOT);int w=reader.getWidth(0),h=reader.getHeight(0);
                if(bytes.length>5242880||!java.util.Set.of("png","jpeg").contains(format)||w<1||h<1||w>4096||h>4096||(long)w*h>16000000)throw new IllegalArgumentException();
                var image=reader.read(0);if(image==null)throw new IllegalArgumentException();return of(image);
            }finally{reader.dispose();}
        }
        catch(Exception e){throw new IllegalArgumentException("Invalid image");}
    }
    private static int rgb(BufferedImage image,int x,int y) {
        int c=image.getRGB(x,y),a=c>>>24;int r=((c>>>16&255)*a+255*(255-a))/255,g=((c>>>8&255)*a+255*(255-a))/255,b=((c&255)*a+255*(255-a))/255;return r<<16|g<<8|b;
    }
    private static int luminance(int c){return 299*(c>>>16&255)+587*(c>>>8&255)+114*(c&255);}
    public static AiImageSignature of(BufferedImage image) {
        long hash=0;float[] histogram=new float[64];
        for(int y=0;y<8;y++)for(int x=0;x<8;x++) {
            int a=rgb(image,x*image.getWidth()/9,y*image.getHeight()/8),b=rgb(image,(x+1)*image.getWidth()/9,y*image.getHeight()/8);
            if(luminance(a)>luminance(b))hash|=1L<<(y*8+x);
        }
        for(int y=0;y<image.getHeight();y++)for(int x=0;x<image.getWidth();x++) {int c=rgb(image,x,y);histogram[((c>>>22)&3)*16+((c>>>14)&3)*4+((c>>>6)&3)]++;}
        float pixels=(float)image.getWidth()*image.getHeight();for(int i=0;i<64;i++)histogram[i]/=pixels;
        return new AiImageSignature(hash,histogram);
    }
    public byte[] bytes(){var out=ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN);for(float v:histogram)out.putFloat(v);return out.array();}
    public static AiImageSignature decode(long hash,byte[] bytes) {
        if(bytes==null||bytes.length!=256)throw new IllegalArgumentException("Invalid histogram");var in=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);float[] h=new float[64];double sum=0;
        for(int i=0;i<64;i++){h[i]=in.getFloat();if(!Float.isFinite(h[i])||h[i]<0||h[i]>1)throw new IllegalArgumentException("Invalid histogram");sum+=h[i];}
        if(Math.abs(sum-1)>0.0001)throw new IllegalArgumentException("Invalid histogram");return new AiImageSignature(hash,h);
    }
    public double score(AiImageSignature other){double intersection=0;for(int i=0;i<64;i++)intersection+=Math.min(histogram[i],other.histogram[i]);return .6*(1-Long.bitCount(dhash^other.dhash)/64.0)+.4*intersection;}
}
