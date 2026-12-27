package com.cupoftea.utils;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Security utility for sanitizing exception messages, parser diagnostics, and storage/JDBC URIs
 * before propagating them in exceptions or logs.
 * <p>
 * Redacts embedded credentials (userinfo, JDBC passwords, bearer/basic tokens, signed-URL
 * query parameters), neutralizes CR/LF log-injection control characters (CWE-117), and bounds
 * excessively long untrusted error payloads.
 */
public final class ErrorSanitizer {

    /**
     * Default maximum length for sanitized error messages.
     */
    public static final int DEFAULT_MAX_MESSAGE_LENGTH = 1024;

    private static final String REDACTED = "***";
    private static final String TRUNCATED_SUFFIX = " ... [truncated]";

    private static final Pattern URI_USERINFO_PASSWORD =
            Pattern.compile("(?i)(://[^\\s/@:]+:)[^\\s/@]+@");

    private static final Pattern ORACLE_JDBC_PASSWORD =
            Pattern.compile("(?i)(:(?:thin|oci):[^\\s/@:]+/)[^\\s/@]+@");

    private static final Pattern AUTH_SCHEME_TOKEN =
            Pattern.compile("(?i)\\b(Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]+");

    private static final Pattern QUOTED_SECRET_KV = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])(password|passwd|pwd|secret|apikey|api_key|api-key|"
                    + "access_key|accesskey|secret_key|secretkey|private_key|privatekey|"
                    + "passphrase|credential|credentials|authorization|access_token|refresh_token|id_token|"
                    + "x-amz-signature|x-amz-security-token|x-amz-credential|x-goog-signature|x-goog-credential)"
                    + "(\\s*[=:]\\s*)(?:\"[^\"]*\"|'[^']*')");

    private static final Pattern UNQUOTED_SECRET_KV = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])(password|passwd|pwd|secret|apikey|api_key|api-key|"
                    + "access_key|accesskey|secret_key|secretkey|private_key|privatekey|"
                    + "passphrase|credential|credentials|authorization|access_token|refresh_token|id_token|"
                    + "x-amz-signature|x-amz-security-token|x-amz-credential|x-goog-signature|x-goog-credential)"
                    + "(\\s*[=:]\\s*)(?!(?:Bearer|Basic)\\b)([^;&,\\s\"'\\)\\]]+)");

    private static final Pattern QUOTED_EQUALS_ONLY_SECRET_KV = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])(token|sig|signature|sas)(\\s*=\\s*)(?:\"[^\"]*\"|'[^']*')");

    private static final Pattern UNQUOTED_EQUALS_ONLY_SECRET_KV = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])(token|sig|signature|sas)(\\s*=\\s*)([^;&,\\s\"'\\)\\]]+)");

    private static final Pattern SENSITIVE_QUERY_KEY = Pattern.compile(
            "(?i)^(password|passwd|pwd|secret|token|access_token|id_token|refresh_token|"
                    + "apikey|api_key|api-key|access_key|accesskey|secret_key|secretkey|"
                    + "private_key|privatekey|passphrase|credential|credentials|auth|authorization|"
                    + "sig|signature|sas|googleaccessid|x-amz-signature|x-amz-security-token|"
                    + "x-amz-credential|x-goog-signature|x-goog-credential)$");

    private ErrorSanitizer() {
    }

    /**
     * Sanitizes an error message by redacting embedded credentials and secret key-value pairs,
     * neutralizing CR/LF control characters, and truncating to {@link #DEFAULT_MAX_MESSAGE_LENGTH}.
     *
     * @param message the raw exception or diagnostic message (may be {@code null})
     * @return a sanitized, non-null message safe for exception propagation and logging
     */
    public static String sanitizeMessage(String message) {
        return sanitizeMessage(message, DEFAULT_MAX_MESSAGE_LENGTH);
    }

    /**
     * Sanitizes an error message with a custom maximum length.
     *
     * @param message   the raw exception or diagnostic message (may be {@code null})
     * @param maxLength maximum length of the returned message; non-positive values disable truncation
     * @return a sanitized, non-null message safe for exception propagation and logging
     */
    public static String sanitizeMessage(String message, int maxLength) {
        if (message == null || message.isEmpty()) {
            return "";
        }
        String sanitized = URI_USERINFO_PASSWORD.matcher(message).replaceAll("$1" + REDACTED + "@");
        sanitized = ORACLE_JDBC_PASSWORD.matcher(sanitized).replaceAll("$1" + REDACTED + "@");
        sanitized = AUTH_SCHEME_TOKEN.matcher(sanitized).replaceAll("$1 " + REDACTED);
        sanitized = QUOTED_SECRET_KV.matcher(sanitized).replaceAll("$1$2" + REDACTED);
        sanitized = UNQUOTED_SECRET_KV.matcher(sanitized).replaceAll("$1$2" + REDACTED);
        sanitized = QUOTED_EQUALS_ONLY_SECRET_KV.matcher(sanitized).replaceAll("$1$2" + REDACTED);
        sanitized = UNQUOTED_EQUALS_ONLY_SECRET_KV.matcher(sanitized).replaceAll("$1$2" + REDACTED);
        sanitized = stripControlChars(sanitized);

        if (maxLength > 0 && sanitized.length() > maxLength) {
            int cut = Math.max(0, maxLength - TRUNCATED_SUFFIX.length());
            sanitized = sanitized.substring(0, cut) + TRUNCATED_SUFFIX;
        }
        return sanitized;
    }

    /**
     * Sanitizes a {@link URI} for safe inclusion in exception messages and logs by redacting
     * userinfo credentials and sensitive query parameters (e.g., presigned URL signatures,
     * SAS tokens, API keys, or passwords).
     *
     * @param uri the URI to sanitize (may be {@code null})
     * @return a sanitized URI string, or {@code ""} if {@code uri} is {@code null}
     */
    public static String sanitizeUri(URI uri) {
        if (uri == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        if (uri.getScheme() != null) {
            sb.append(uri.getScheme()).append(':');
        }
        if (uri.isOpaque()) {
            sb.append(sanitizeMessage(uri.getRawSchemeSpecificPart(), 0));
        } else {
            String rawAuthority = uri.getRawAuthority();
            if (rawAuthority != null) {
                sb.append("//");
                String rawUserInfo = uri.getRawUserInfo();
                if (rawUserInfo != null) {
                    int colonIdx = rawUserInfo.indexOf(':');
                    if (colonIdx >= 0) {
                        sb.append(rawUserInfo, 0, colonIdx).append(':').append(REDACTED).append('@');
                    } else {
                        sb.append(REDACTED).append('@');
                    }
                    int atIdx = rawAuthority.indexOf('@');
                    if (atIdx >= 0 && atIdx + 1 < rawAuthority.length()) {
                        sb.append(rawAuthority.substring(atIdx + 1));
                    }
                } else {
                    sb.append(rawAuthority);
                }
            }
            if (uri.getRawPath() != null) {
                sb.append(uri.getRawPath());
            }
            String rawQuery = uri.getRawQuery();
            if (rawQuery != null) {
                sb.append('?').append(sanitizeQueryString(rawQuery));
            }
        }
        if (uri.getRawFragment() != null) {
            sb.append('#').append(sanitizeMessage(uri.getRawFragment(), 0));
        }
        return stripControlChars(sb.toString());
    }

    /**
     * Sanitizes a raw URI string, falling back to {@link #sanitizeMessage(String)} if the input
     * cannot be parsed as a valid {@link URI}.
     *
     * @param rawUri the raw URI string (may be {@code null})
     * @return a sanitized URI string
     */
    public static String sanitizeUri(String rawUri) {
        if (rawUri == null || rawUri.isEmpty()) {
            return "";
        }
        try {
            return sanitizeUri(URI.create(rawUri));
        } catch (IllegalArgumentException e) {
            return sanitizeMessage(rawUri);
        }
    }

    private static String sanitizeQueryString(String rawQuery) {
        String[] pairs = rawQuery.split("&", -1);
        StringBuilder sb = new StringBuilder(rawQuery.length());
        for (int i = 0; i < pairs.length; i++) {
            if (i > 0) {
                sb.append('&');
            }
            String pair = pairs[i];
            int eqIdx = pair.indexOf('=');
            if (eqIdx < 0) {
                sb.append(pair);
            } else {
                String key = pair.substring(0, eqIdx);
                String normalizedKey = key.trim().toLowerCase(Locale.ROOT);
                if (SENSITIVE_QUERY_KEY.matcher(normalizedKey).matches()) {
                    sb.append(key).append('=').append(REDACTED);
                } else {
                    sb.append(pair);
                }
            }
        }
        return sb.toString();
    }

    private static String stripControlChars(String input) {
        StringBuilder sb = null;
        int len = input.length();
        for (int i = 0; i < len; i++) {
            char c = input.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t') {
                if (sb == null) {
                    sb = new StringBuilder(len);
                    sb.append(input, 0, i);
                }
                sb.append(' ');
            } else if (c < 0x20 || c == 0x7F) {
                if (sb == null) {
                    sb = new StringBuilder(len);
                    sb.append(input, 0, i);
                }
                // Drop non-printable ASCII control character
            } else if (sb != null) {
                sb.append(c);
            }
        }
        return sb != null ? sb.toString() : input;
    }
}
