package dev.jackteng.figura.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Base64;

@Component
public class PushDeviceCipher {
    private final byte[] key;
    private final SecureRandom random=new SecureRandom();
    /** A private random secret of at least 32 characters, domain-separated to a 256-bit AES key. */
    public PushDeviceCipher(@Value("${SHOP_PUSH_DEVICE_KEY:}") String secret) {
        key=secret!=null&&secret.length()>=32?digest("figura-push-device-v1|"+secret):null;
    }
    public boolean available(){return key!=null;}
    public static byte[] digest(String value){try{return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));}catch(Exception e){throw new IllegalStateException(e);}}
    public static String hash(String value){return java.util.HexFormat.of().formatHex(digest(value));}
    public static String mask(String value){return "******"+value.substring(Math.max(0,value.length()-6));}
    public String encrypt(String owner,String id,String plaintext){
        if(!available())throw new IllegalStateException("Push key unavailable");
        try{byte[] nonce=new byte[12];random.nextBytes(nonce);var c=cipher(Cipher.ENCRYPT_MODE,nonce,owner,id);
            byte[] encrypted=c.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(12+encrypted.length).put(nonce).put(encrypted).array());
        }catch(Exception e){throw new IllegalStateException("Push encryption failed");}
    }
    public String decrypt(String owner,String id,String envelope){
        try{byte[] bytes=Base64.getDecoder().decode(envelope);if(bytes.length<28)throw new IllegalArgumentException();
            return new String(cipher(Cipher.DECRYPT_MODE,java.util.Arrays.copyOf(bytes,12),owner,id).doFinal(bytes,12,bytes.length-12),StandardCharsets.UTF_8);
        }catch(Exception e){throw new IllegalStateException("Push decryption failed");}
    }
    private Cipher cipher(int mode,byte[] nonce,String owner,String id)throws Exception{
        var c=Cipher.getInstance("AES/GCM/NoPadding");c.init(mode,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,nonce));
        c.updateAAD(("v1|"+owner+"|"+id).getBytes(StandardCharsets.UTF_8));return c;
    }
}
