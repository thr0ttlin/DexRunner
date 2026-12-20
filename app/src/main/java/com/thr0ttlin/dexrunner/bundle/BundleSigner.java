package com.thr0ttlin.dexrunner.bundle;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Cryptographic primitives shared with DEXLab.
 * <p>
 * Format v2:
 * <p>
 * - PBKDF2-HMAC-SHA256(password UTF-8, signer salt, iterations) -> 32-byte key
 * <p>
 * - HMAC-SHA256(key, exact config.json bytes) -> signature.bin (32 raw bytes)
 * <p>
 * - signer ID = SHA-256("DEXLAB-SIGNER-V2\\0" || salt), rendered as "sha256:" + lowercase hex
 */
public final class BundleSigner {
    public static final String KDF_ALGORITHM = "PBKDF2-HMAC-SHA256";
    public static final int KEY_LENGTH_BYTES = 32;
    public static final int DEFAULT_ITERATIONS = 600_000;
    public static final int MIN_ITERATIONS = 100_000;
    public static final int MAX_ITERATIONS = 2_000_000;
    public static final int MIN_SALT_BYTES = 16;
    public static final int MAX_SALT_BYTES = 64;
    private static final byte[] SIGNER_ID_PREFIX = "DEXLAB-SIGNER-V2\0".getBytes(StandardCharsets.UTF_8);
    private BundleSigner() {}
    public static byte[] deriveKey(char[] password, byte[] salt, int iterations) throws Exception {
        if (password == null || password.length == 0) {
            throw new IllegalArgumentException("Signing password must not be empty");
        }
        if (salt == null || salt.length < MIN_SALT_BYTES || salt.length > MAX_SALT_BYTES) {
            throw new IllegalArgumentException("Invalid signer salt length");
        }
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) {
            throw new IllegalArgumentException("Unsupported PBKDF2 iteration count");
        }

        byte[] passwordBytes;
        try {
            java.nio.ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(password));
            passwordBytes = new byte[encoded.remaining()];
            encoded.get(passwordBytes);
            if (encoded.hasArray()) Arrays.fill(encoded.array(), (byte) 0);
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("Password contains invalid Unicode", e);
        }

        byte[] block = ByteBuffer.allocate(salt.length + 4).put(salt).putInt(1).array();
        byte[] u = null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(passwordBytes, "HmacSHA256"));

            u = mac.doFinal(block);
            byte[] result = u.clone();

            for (int i = 1; i < iterations; i++) {
                byte[] previous = u;
                u = mac.doFinal(previous);
                Arrays.fill(previous, (byte) 0);
                for (int j = 0; j < result.length; j++) {
                    result[j] ^= u[j];
                }
            }
            return result;
        } finally {
            Arrays.fill(passwordBytes, (byte) 0);
            Arrays.fill(block, (byte) 0);
            if (u != null) Arrays.fill(u, (byte) 0);
        }
    }

    public static byte[] hmacSha256(byte[] key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    public static boolean verifyHmac(byte[] key, byte[] data, byte[] signature) throws Exception {
        if (signature == null || signature.length != KEY_LENGTH_BYTES) { return false; }
        byte[] expected = hmacSha256(key, data);
        try { return MessageDigest.isEqual(expected, signature); }
        finally { Arrays.fill(expected, (byte) 0); }
    }

    public static String signerId(byte[] salt) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(SIGNER_ID_PREFIX);
        byte[] hash = digest.digest(salt);
        return "sha256:" + toHex(hash);
    }

    public static String sha256Hex(byte[] data) throws Exception {
        return toHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    public static String toHex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            out.append(Character.forDigit((value >>> 4) & 0x0f, 16));
            out.append(Character.forDigit(value & 0x0f, 16));
        }
        return out.toString();
    }
}
