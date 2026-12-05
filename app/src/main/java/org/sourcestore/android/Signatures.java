package org.sourcestore.android;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

final class Signatures {
    private Signatures() {}

    static String fingerprint(String value) {
        if (value == null) throw new IllegalArgumentException(UiText.get(R.string.copy_certificate_fingerprint_is_empty_562, "证书指纹为空"));
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-f0-9]{64}|(?:[a-f0-9]{2}:){31}[a-f0-9]{2}")) {
            throw new IllegalArgumentException(UiText.get(R.string.copy_invalid_sha_256_fingerprint_76, "SHA-256 指纹无效"));
        }
        return normalized.replace(":", "");
    }

    static List<String> normalize(Collection<String> values) {
        if (values == null || values.isEmpty() || values.size() > 16) {
            throw new IllegalArgumentException(UiText.get(R.string.copy_missing_signature_evidence_545, "缺少签名证据"));
        }
        TreeSet<String> sorted = new TreeSet<>();
        for (String value : values) sorted.add(fingerprint(value));
        return List.copyOf(sorted);
    }

    static boolean matches(Collection<String> expected, Collection<String> actual) {
        try {
            return normalize(expected).equals(normalize(actual));
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    static String hex(byte[] bytes) {
        char[] encoded = new char[bytes.length * 2];
        final String digits = "0123456789abcdef";
        for (int i = 0; i < bytes.length; i++) {
            encoded[i * 2] = digits.charAt((bytes[i] & 255) >>> 4);
            encoded[i * 2 + 1] = digits.charAt(bytes[i] & 15);
        }
        return new String(encoded);
    }
}
