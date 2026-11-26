package com.snmp.browser.security;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * High-performance AES-GCM-256 authenticated encryption utility for credentials at rest.
 * Uses 128-bit authentication tag and a random 96-bit IV per encryption.
 */
public final class CredentialCipher {

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int TAG_LENGTH_BIT = 128;
    private static final int IV_LENGTH_BYTE = 12;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    // Default master key (In production, inject via environment variable SNMP_MASTER_KEY)
    private final SecretKey secretKey;

    public CredentialCipher() {
        this(resolveMasterKey());
    }

    public CredentialCipher(byte[] keyBytes) {
        if (keyBytes == null || keyBytes.length != 32) {
            throw new IllegalArgumentException("AES-256 requires exactly a 32-byte secret key");
        }
        this.secretKey = new SecretKeySpec(keyBytes, "AES");
    }

    public String encrypt(String plainText) {
        if (plainText == null || plainText.isBlank()) {
            return plainText;
        }
        try {
            byte[] iv = new byte[IV_LENGTH_BYTE];
            SECURE_RANDOM.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(TAG_LENGTH_BIT, iv));

            byte[] cipherText = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));

            // Format: Base64(IV + CipherText)
            byte[] combined = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(cipherText, 0, combined, iv.length, cipherText.length);

            return "ENC:" + Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to encrypt credential", e);
        }
    }

    public String decrypt(String encryptedText) {
        if (encryptedText == null || !encryptedText.startsWith("ENC:")) {
            return encryptedText; // Not encrypted, return as is (e.g. legacy/plain)
        }
        try {
            byte[] combined = Base64.getDecoder().decode(encryptedText.substring(4));
            if (combined.length < IV_LENGTH_BYTE) {
                throw new IllegalArgumentException("Malformed encrypted payload: insufficient bytes for IV");
            }

            byte[] iv = new byte[IV_LENGTH_BYTE];
            System.arraycopy(combined, 0, iv, 0, IV_LENGTH_BYTE);

            int cipherTextLength = combined.length - IV_LENGTH_BYTE;
            byte[] cipherText = new byte[cipherTextLength];
            System.arraycopy(combined, IV_LENGTH_BYTE, cipherText, 0, cipherTextLength);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(TAG_LENGTH_BIT, iv));

            byte[] plainBytes = cipher.doFinal(cipherText);
            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to decrypt credential", e);
        }
    }

    private static byte[] resolveMasterKey() {
        String envKey = System.getenv("SNMP_MASTER_KEY");
        if (envKey != null && !envKey.isBlank()) {
            byte[] raw = envKey.getBytes(StandardCharsets.UTF_8);
            byte[] key32 = new byte[32];
            System.arraycopy(raw, 0, key32, 0, Math.min(raw.length, 32));
            return key32;
        }
        // Fallback deterministic 256-bit key for local development
        return "SNMP_Enterprise_Vault_Key_2026_!".getBytes(StandardCharsets.UTF_8);
    }
}
