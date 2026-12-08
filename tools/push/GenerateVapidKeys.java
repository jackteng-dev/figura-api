import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

/**
 * Generates one VAPID key pair (P-256) for Web Push. JDK only:
 *   java tools/push/GenerateVapidKeys.java
 * Prints env lines for the private environment file. Generate a separate pair for the sandbox and for
 * production; never commit the private key. Rotating keys invalidates existing browser subscriptions.
 */
public class GenerateVapidKeys {
    public static void main(String[] args) throws Exception {
        var kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        var pair = kpg.generateKeyPair();
        var pub = (ECPublicKey) pair.getPublic();
        byte[] point = new byte[65];
        point[0] = 4;
        copy32(pub.getW().getAffineX().toByteArray(), point, 1);
        copy32(pub.getW().getAffineY().toByteArray(), point, 33);
        byte[] d = new byte[32];
        copy32(((ECPrivateKey) pair.getPrivate()).getS().toByteArray(), d, 0);
        var b64 = Base64.getUrlEncoder().withoutPadding();
        System.out.println("SHOP_PUSH_WEB_PUBLIC_KEY=" + b64.encodeToString(point));
        System.out.println("SHOP_PUSH_WEB_PRIVATE_KEY=" + b64.encodeToString(d));
    }
    private static void copy32(byte[] src, byte[] dst, int at) {
        int n = Math.min(32, src.length);
        System.arraycopy(src, src.length - n, dst, at + 32 - n, n);
    }
}
