package com.local.tvadb;

import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;

public class AdbCrypto {

    private static final String TAG = "TvAdb";

    private static final String PRIV_PEM =
        "MIIEvgIBADANBgkqhkiG9w0BAQEFAASCBKgwggSkAgEAAoIBAQDG7QaPMa79ryI0" +
        "HifrbA0cdOGjra2eKEszbxt21nT9nQbdScOz2ZoT2iv9CKXwTXmnsxLoYK61gvH/" +
        "todGiWXGWvqIrLTGkiBbXPiXBsBiGFJglTXEBw+FCMTn1OSoA/z9vadO0qVPSYGa" +
        "K73BEDMHKf0RoJiWs3ed0MSoVcnSRzXTO6Sa8R4PBQuk3x5+ve11TJ/5FjWsCZY5" +
        "UAJPjQs1m+dFHkoZAUwc1xjVrU8SotXxvOyStfA9Md4vsabq4a950Cl2oFRl1mtZ" +
        "jY+o48CLWTA0Y6ySIMvZcswuAAxC7ZT/v3wZl40BMjPwr5gTmKyfR3iJeF9HK8VV" +
        "Ly17rZODAgMBAAECggEADQJnUWoQZarUc9AdEDpqyRejwg6Tsio0cNKtWyI/WG6y" +
        "ijpOwC5U80NraQrtvz9x21PMwsG/60L7DJwlUKmfrE8630FcOThJQXBdGZNpdYDd" +
        "sk9PytgjXbHrHrY/lfVc0ENc87y27u6BuVFvAXdLvwYx9Lsp/4ERK5MBqXii0EuW" +
        "ZrIICFg5CYmaVJUBHrkawmaJEMrS+pqHqM/paAtjAwh8mW2UX/Czwi1kgY48e3X4" +
        "zWhSNuy+L5pskLMEQCxpY37y9DjQzKfmrzFNKwJW7e+kuGw8+h9vzoSPmvz8Gg++" +
        "C135Ph/96wk0wuKA6X/3DJH9lzL7tZ1aucvNkRYzIQKBgQDkgaXbxRuma58hcJKu" +
        "pRXsW/7ivwNDMbVO9ED0/CfHcja+8cajbS8mkSVKky5+I+7/4H+jhzmAJtnuGnDv" +
        "EmQL1NpfVTr7AvUHIHOaK6oOD9yMydZ5+3S1O0UFW8VADi3h3h5Q9eqTjdL1umz+" +
        "Mp0xzCH1p2BCkjPZCM6T0TZ2ewKBgQDe3EA1ZppAs5szinfRdtm64v34/xFoavLI" +
        "zWMEujO+5m0u5p/Q3mg0bOzHCRxhQbL7+QqoTGoYJR61ANmwIRUFAjy4npo1V17c" +
        "z57GhfmrxrYtoEAuvov1Sqe8kx7HfBMx7iRMOTlV+EMurUjxzNxjQmuBI8MfazLq" +
        "UXuEOskMmQKBgQDhnMxo4AV73DjC6IY7H041D2Pq9tO+zV6JdQqJmEmiV7eL8eXB" +
        "SDVMq/SY3BcEfnAkfcEocYQpbrKvr7WfppXXRLLTe7B/U50gCz94kfIWbjzBWSuF" +
        "RuwlYD62mrR3mUheAVQHdbbFNzt6WTXyCYFBQJ6rEDYvpHDCsjpcoi1W7wKBgQCB" +
        "cAsa+Oy+h5Ks7M+KqSzsjspTxFGoA/XfCutn434KcmsXwnswJP0A9gLP10rUcgQy" +
        "tQKrnTZBr82V81h8I7rBnfsGf5exQ32lYjElvMq2KkPFXD3q6GEBpsqljA1kb3v2" +
        "lAog+1uBwx/CDINBbWrTe9BUwSCjLu/ziD/lHP+IgQKBgHgcTWkhgT838uAP009h" +
        "aXoqRkMZaEfz1lVsKFGnhWjeD3BhfWkKe/q4lTokcaVJHovRX+9ZlmQbdqkle0Os" +
        "7sE/iKyiTpmIzrMlZ7mY+RP+52WWDJpOBtIuhNhLDA5Zbi2NdUcFTB6uj5pAb09H" +
        "gCnJSz6r6/XKq8luJFW7xzsv";

    private final RSAPrivateKey priv;
    private final byte[] pubBlob;

    public AdbCrypto() {
        try {
            byte[] pkcs8 = Base64.decode(PRIV_PEM, Base64.DEFAULT);
            KeyFactory kf = KeyFactory.getInstance("RSA");
            this.priv = (RSAPrivateKey) kf.generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
            RSAPublicKey pub = derivePublic(priv);
            this.pubBlob = buildAdbPublicKeyBlob(pub);
            Log.d(TAG, "pubBlob = " + Base64.encodeToString(pubBlob, Base64.NO_WRAP));
        } catch (Exception e) {
            throw new RuntimeException("ADB key load failed", e);
        }
    }

    public byte[] getPublicKeyBlob() { return pubBlob; }

    /**
     * ADB signs SHA1-DigestInfo(token) with PKCS#1 v1.5 padding.
     * The token is NOT hashed again — we wrap it in the SHA1 DigestInfo
     * prefix and use NONEwithRSA so Java does not hash it.
     */
    public byte[] sign(byte[] token20) {
        try {
            byte[] digestInfo = buildSha1DigestInfo(token20);
            Signature s = Signature.getInstance("NONEwithRSA");
            s.initSign(priv);
            s.update(digestInfo);
            byte[] sig = s.sign();
            Log.d(TAG, "token len=" + token20.length + " sig len=" + sig.length);
            return sig;
        } catch (Exception e) {
            Log.e(TAG, "sign failed", e);
            throw new RuntimeException("sign failed", e);
        }
    }

    private static byte[] buildSha1DigestInfo(byte[] token20) {
        byte[] prefix = {
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        };
        byte[] out = new byte[prefix.length + token20.length];
        System.arraycopy(prefix, 0, out, 0, prefix.length);
        System.arraycopy(token20, 0, out, prefix.length, token20.length);
        return out;
    }

    private static RSAPublicKey derivePublic(RSAPrivateKey priv) throws Exception {
        java.security.interfaces.RSAPrivateCrtKey crt =
                (java.security.interfaces.RSAPrivateCrtKey) priv;
        java.security.spec.RSAPublicKeySpec spec =
                new java.security.spec.RSAPublicKeySpec(
                        priv.getModulus(), crt.getPublicExponent());
        return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(spec);
    }

    private static byte[] buildAdbPublicKeyBlob(RSAPublicKey pub) throws Exception {
        java.math.BigInteger n = pub.getModulus();
        java.math.BigInteger e = pub.getPublicExponent();
        int words = n.bitLength() / 32;
        int bytes = words * 4;

        byte[] nBytes = toLittleEndian(n, bytes);
        byte[] rr = computeRR(n, bytes);
        int n0inv = computeN0Inv(n, words);

        ByteArrayOutputStream b = new ByteArrayOutputStream(524);
        writeIntLE(b, words);
        writeIntLE(b, n0inv);
        b.write(nBytes);
        b.write(rr);
        writeIntLE(b, e.intValue());

        byte[] blob = b.toByteArray();
        String b64 = Base64.encodeToString(blob, Base64.NO_WRAP);
        String full = b64 + " tvadb@phone";
        byte[] out = new byte[full.length() + 1];
        System.arraycopy(full.getBytes("US-ASCII"), 0, out, 0, full.length());
        out[out.length - 1] = 0;
        return out;
    }

    private static byte[] toLittleEndian(java.math.BigInteger n, int bytes) {
        byte[] be = n.toByteArray();
        if (be.length > bytes) be = java.util.Arrays.copyOfRange(be, be.length - bytes, be.length);
        byte[] out = new byte[bytes];
        for (int i = 0; i < bytes; i++) {
            int srcIdx = be.length - 1 - i;
            out[i] = srcIdx >= 0 ? be[srcIdx] : 0;
        }
        return out;
    }

    private static byte[] computeRR(java.math.BigInteger n, int bytes) {
        java.math.BigInteger R = java.math.BigInteger.ONE.shiftLeft(bytes * 8);
        java.math.BigInteger rr = R.multiply(R).mod(n);
        return toLittleEndian(rr, bytes);
    }

    private static int computeN0Inv(java.math.BigInteger n, int words) {
        long n0 = n.and(java.math.BigInteger.valueOf(0xFFFFFFFFL)).longValue();
        long inv = modInversePow2(n0);
        long n0inv = (-inv) & 0xFFFFFFFFL;
        return (int) n0inv;
    }

    private static long modInversePow2(long a) {
        long x = 1;
        for (int i = 0; i < 5; i++) {
            x = x * (2 - a * x);
        }
        return x & 0xFFFFFFFFL;
    }

    private static void writeIntLE(ByteArrayOutputStream b, int v) {
        b.write( v        & 0xFF);
        b.write((v >>>  8) & 0xFF);
        b.write((v >>> 16) & 0xFF);
        b.write((v >>> 24) & 0xFF);
    }
}