package com.cupoftea.storage;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import com.cupoftea.storage.cloud.CloudStorageFileSystem;
import com.cupoftea.storage.http.HttpRangeSeekableByteChannel;
import com.cupoftea.storage.http.HttpStorageFileSystem;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageErrorHygieneTest {

    @Test
    void cloudStorageErrorsRedactUriCredentialsAndSignedTokens() {
        CloudStorageFileSystem fs = new CloudStorageFileSystem();
        // Use a scheme that does not resolve to an external HTTP endpoint so the test stays fully offline
        URI secretUri = URI.create(
                "azure://akid:superSecretKey@private-bucket/reports/q4.parquet"
                        + "?X-Amz-Signature=abcd1234&X-Amz-Security-Token=sessionTokenXYZ"
        );

        IOException streamEx = assertThrows(IOException.class, () -> fs.openInputStream(secretUri));
        assertFalse(streamEx.getMessage().contains("superSecretKey"));
        assertFalse(streamEx.getMessage().contains("abcd1234"));
        assertFalse(streamEx.getMessage().contains("sessionTokenXYZ"));
        assertTrue(streamEx.getMessage().contains("private-bucket/reports/q4.parquet"));

        IOException seekableEx = assertThrows(IOException.class, () -> fs.openSeekable(secretUri));
        assertFalse(seekableEx.getMessage().contains("superSecretKey"));
        assertFalse(seekableEx.getMessage().contains("abcd1234"));
        assertFalse(seekableEx.getMessage().contains("sessionTokenXYZ"));
        assertTrue(seekableEx.getMessage().contains("private-bucket/reports/q4.parquet"));
    }

    @Test
    void httpStorageErrorsRedactUriCredentialsAndSignedTokens() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/data.csv", exchange -> {
            exchange.sendResponseHeaders(403, -1);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            URI secretHttpUri = URI.create(
                    "http://alice:myHttpSecret@127.0.0.1:" + port + "/data.csv"
                            + "?sig=sasSecret999&token=bearerTok888&format=csv"
            );

            HttpStorageFileSystem httpFs = new HttpStorageFileSystem();
            IOException getEx = assertThrows(IOException.class, () -> httpFs.openInputStream(secretHttpUri));
            assertFalse(getEx.getMessage().contains("myHttpSecret"));
            assertFalse(getEx.getMessage().contains("sasSecret999"));
            assertFalse(getEx.getMessage().contains("bearerTok888"));
            assertTrue(getEx.getMessage().contains("format=csv"));

            try (HttpRangeSeekableByteChannel ch = new HttpRangeSeekableByteChannel(secretHttpUri, 128)) {
                IOException rangeEx = assertThrows(IOException.class, () -> ch.read(ByteBuffer.allocate(16)));
                assertFalse(rangeEx.getMessage().contains("myHttpSecret"));
                assertFalse(rangeEx.getMessage().contains("sasSecret999"));
                assertFalse(rangeEx.getMessage().contains("bearerTok888"));
                assertTrue(rangeEx.getMessage().contains("format=csv"));
            }
        } finally {
            server.stop(0);
        }
    }
}
