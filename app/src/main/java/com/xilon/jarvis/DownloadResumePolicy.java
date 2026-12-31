package com.xilon.jarvis;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure HTTP resume checks. A partial response is never accepted on weak or unknown validators. */
public final class DownloadResumePolicy {
    private static final Pattern RANGE = Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)");
    private DownloadResumePolicy() {}

    public static boolean strongEtag(String value) {
        if (value == null || value.length() < 2 || value.length() > 1024 ||
                value.charAt(0) != '"' || value.charAt(value.length() - 1) != '"') return false;
        for (int i = 1; i < value.length() - 1; i++) {
            char c = value.charAt(i);
            if (c <= 32 || c == '"' || c == 127) return false;
        }
        return true;
    }

    public static boolean acceptsRange(long offset, long total, String storedTag, String responseTag,
                                       String contentRange, long contentLength, String encoding) {
        if (offset <= 0 || total <= offset || !strongEtag(storedTag) ||
                !storedTag.equals(responseTag) || contentRange == null ||
                !identityEncoding(encoding)) return false;
        Matcher m = RANGE.matcher(contentRange);
        if (!m.matches()) return false;
        try {
            return Long.parseLong(m.group(1)) == offset &&
                   Long.parseLong(m.group(2)) == total - 1 &&
                   Long.parseLong(m.group(3)) == total &&
                   (contentLength < 0 || contentLength == total - offset);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public static boolean identityEncoding(String encoding) {
        return encoding == null || encoding.isEmpty() || "identity".equalsIgnoreCase(encoding);
    }

    public static String key(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(64);
            for (byte b : hash) {
                result.append(Character.forDigit((b & 255) >>> 4, 16));
                result.append(Character.forDigit(b & 15, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
