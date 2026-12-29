package com.cupoftea.security;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.channels.SeekableByteChannel;

import org.junit.jupiter.api.Test;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ImportException;
import com.cupoftea.importers.ParquetImporter;
import com.cupoftea.storage.StorageFileSystem;
import com.cupoftea.storage.StorageRegistry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParquetErrorHygieneTest {

    @Test
    void importFromUriRedactsCredentialsAndSignedTokens() {
        StorageFileSystem failingFs = new StorageFileSystem() {
            @Override
            public boolean supports(String scheme) {
                return "mockerr".equalsIgnoreCase(scheme);
            }

            @Override
            public SeekableByteChannel openSeekable(URI uri) throws IOException {
                throw new IOException("simulated failure");
            }

            @Override
            public InputStream openInputStream(URI uri) throws IOException {
                throw new IOException("simulated failure");
            }

            @Override
            public OutputStream openOutputStream(URI uri) throws IOException {
                throw new IOException("simulated failure");
            }

            @Override
            public long size(URI uri) throws IOException {
                throw new IOException("simulated failure");
            }

            @Override
            public boolean exists(URI uri) throws IOException {
                return false;
            }
        };

        StorageRegistry.register(failingFs);
        try {
            URI secretUri = URI.create(
                    "mockerr://bob:parquetSecret@bucket.internal/events.parquet"
                            + "?X-Amz-Signature=deadbeef&sig=sasTok"
            );
            ParquetImporter importer = new ParquetImporter(new CupOfTea());
            ImportException ex = assertThrows(ImportException.class, () -> importer.importFromUri(secretUri));
            assertFalse(ex.getMessage().contains("parquetSecret"));
            assertFalse(ex.getMessage().contains("deadbeef"));
            assertFalse(ex.getMessage().contains("sasTok"));
            assertTrue(ex.getMessage().contains("bucket.internal/events.parquet"));
        } finally {
            StorageRegistry.reload();
        }
    }
}
