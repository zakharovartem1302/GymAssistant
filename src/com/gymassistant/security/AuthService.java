package com.gymassistant.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * Password hashing and session token utilities.
 */
public class AuthService {

    private static final String PEPPER = "GymAssistant#2026!JavaBasic";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    public static String hashPassword(String username, String rawPassword) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String payload = username.toLowerCase().trim() + ":" + rawPassword + ":" + PEPPER;
            byte[] digest = md.digest(payload.getBytes(StandardCharsets.UTF_8));
            return toHex(digest);
        } catch (Exception e) {
            throw new RuntimeException("Failed to hash password", e);
        }
    }

    public static boolean verifyPassword(String username, String rawPassword, String storedHash) {
        if (rawPassword == null || storedHash == null) return false;
        return hashPassword(username, rawPassword).equals(storedHash);
    }

    public static String generateToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return toHex(bytes);
    }

    private static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }
}
