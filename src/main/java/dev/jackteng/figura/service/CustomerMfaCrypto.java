package dev.jackteng.figura.service;

import javax.crypto.*;
import javax.crypto.spec.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** Staff MFA algorithms, with customer-specific derived keys and owner-bound AAD. */
final class CustomerMfaCrypto {
    private final byte[] key,backupKey;private final SecureRandom random=new SecureRandom();
    CustomerMfaCrypto(String secret){boolean valid=secret!=null&&secret.length()>=32;key=valid?PushDeviceCipher.digest("figura-customer-mfa-v1|"+secret):null;backupKey=valid?PushDeviceCipher.digest("figura-customer-backup-v1|"+secret):null;}
    boolean available(){return key!=null;}
    String encrypt(String owner,byte[] plain){try{byte[] iv=new byte[12];random.nextBytes(iv);byte[] out=cipher(Cipher.ENCRYPT_MODE,owner,iv).doFinal(plain);return "v1:"+Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length+out.length).put(iv).put(out).array());}catch(Exception e){throw new IllegalStateException("Customer MFA encryption failed");}}
    byte[] decrypt(String owner,String envelope){try{byte[] raw=Base64.getDecoder().decode(envelope.substring(3));return cipher(Cipher.DECRYPT_MODE,owner,Arrays.copyOf(raw,12)).doFinal(raw,12,raw.length-12);}catch(Exception e){throw new IllegalStateException("Customer MFA decryption failed");}}
    private Cipher cipher(int mode,String owner,byte[] iv)throws Exception{var c=Cipher.getInstance("AES/GCM/NoPadding");c.init(mode,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv));c.updateAAD(("customer-mfa-v1|"+owner).getBytes(StandardCharsets.UTF_8));return c;}
    String hash(String owner,String value){try{var m=Mac.getInstance("HmacSHA256");m.init(new SecretKeySpec(backupKey,"HmacSHA256"));return HexFormat.of().formatHex(m.doFinal((owner+"|"+value).getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException("Customer MFA hashing failed");}}
    static long matchingStep(byte[] secret,String code,long now,long last){
        if(code==null||!code.matches("[0-9]{6}"))return -1;
        for(long step=now-1;step<=now+1;step++)if(step>last&&MessageDigest.isEqual(StaffMfaService.totp(secret,step).getBytes(StandardCharsets.US_ASCII),code.getBytes(StandardCharsets.US_ASCII)))return step;
        return -1;
    }
}
