package com.cupoftea.security;

import java.net.URI;

import org.junit.jupiter.api.Test;

import com.cupoftea.utils.ErrorSanitizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ErrorSanitizerTest {

    @Test
    void handlesNullAndEmptyInputs() {
        assertEquals("", ErrorSanitizer.sanitizeMessage(null));
        assertEquals("", ErrorSanitizer.sanitizeMessage(""));
        assertEquals("", ErrorSanitizer.sanitizeUri((URI) null));
        assertEquals("", ErrorSanitizer.sanitizeUri((String) null));
        assertEquals("", ErrorSanitizer.sanitizeUri(""));
    }

    @Test
    void redactsJdbcAndAuthCredentialsFromMessages() {
        String raw = "Failed connecting to jdbc:postgresql://admin:s3cr3t@db.internal:5432/prod"
                + "?password=\"my pass\"&api_key='key-999'&token=tok123 "
                + "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig "
                + "Oracle jdbc:oracle:thin:scott/tiger@//ora.local:1521/orcl";

        String sanitized = ErrorSanitizer.sanitizeMessage(raw);
        assertFalse(sanitized.contains("s3cr3t"));
        assertFalse(sanitized.contains("my pass"));
        assertFalse(sanitized.contains("key-999"));
        assertFalse(sanitized.contains("tok123"));
        assertFalse(sanitized.contains("eyJhbGciOiJIUzI1NiJ9"));
        assertFalse(sanitized.contains("tiger"));
        assertTrue(sanitized.contains("jdbc:postgresql://admin:***@db.internal:5432/prod"));
        assertTrue(sanitized.contains("Bearer ***"));
        assertTrue(sanitized.contains("jdbc:oracle:thin:scott/***@//ora.local:1521/orcl"));
    }

    @Test
    void redactsUserInfoAndSensitiveQueryParamsInUris() {
        URI presigned = URI.create(
                "https://alice:topSecret@bucket.s3.amazonaws.com/data/sales.parquet"
                        + "?format=parquet&key=customer_id&X-Amz-Signature=deadbeef1234&X-Amz-Security-Token=tok999&sig=sasVal"
        );
        String sanitized = ErrorSanitizer.sanitizeUri(presigned);
        assertFalse(sanitized.contains("topSecret"));
        assertFalse(sanitized.contains("deadbeef1234"));
        assertFalse(sanitized.contains("tok999"));
        assertFalse(sanitized.contains("sasVal"));
        assertTrue(sanitized.contains("https://alice:***@bucket.s3.amazonaws.com/data/sales.parquet"));
        assertTrue(sanitized.contains("format=parquet"));
        assertTrue(sanitized.contains("key=customer_id"));
        assertTrue(sanitized.contains("X-Amz-Signature=***"));
        assertTrue(sanitized.contains("X-Amz-Security-Token=***"));
        assertTrue(sanitized.contains("sig=***"));
    }

    @Test
    void doesNotOverRedactParserDiagnostics() {
        String jsonDiag = "Unexpected token: START_OBJECT at line 3";
        String sigDiag = "Invalid signature: bad header";
        assertEquals(jsonDiag, ErrorSanitizer.sanitizeMessage(jsonDiag));
        assertEquals(sigDiag, ErrorSanitizer.sanitizeMessage(sigDiag));
    }

    @Test
    void neutralizesCrlfLogInjectionAndTruncatesLongMessages() {
        String injected = "Invalid token\r\n2026-12-27 INFO Forged log entry\u0007";
        String sanitized = ErrorSanitizer.sanitizeMessage(injected);
        assertFalse(sanitized.contains("\r"));
        assertFalse(sanitized.contains("\n"));
        assertFalse(sanitized.contains("\u0007"));
        assertTrue(sanitized.contains("Invalid token"));

        String huge = "x".repeat(ErrorSanitizer.DEFAULT_MAX_MESSAGE_LENGTH + 500);
        String truncated = ErrorSanitizer.sanitizeMessage(huge);
        assertTrue(truncated.length() <= ErrorSanitizer.DEFAULT_MAX_MESSAGE_LENGTH);
        assertTrue(truncated.endsWith("... [truncated]"));
    }
}
