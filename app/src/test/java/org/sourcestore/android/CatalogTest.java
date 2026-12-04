package org.sourcestore.android;

import org.junit.Test;

import static org.junit.Assert.*;

public class CatalogTest {
    private static final String EMPTY = """
            {"schemaVersion":1,"sourceId":"test","generatedAt":"2026-01-01T00:00:00Z","apps":[]}
            """;

    @Test public void allowsAnEmptyCatalog() {
        assertTrue(Catalog.parse(EMPTY).apps().isEmpty());
    }

    @Test public void rejectsUnknownVersionsAndInvalidDates() {
        assertThrows(RuntimeException.class, () -> Catalog.parse(EMPTY.replace("Version\":1", "Version\":2")));
        assertThrows(RuntimeException.class, () -> Catalog.parse(EMPTY.replace("2026-01-01T00:00:00Z", "today")));
    }

    @Test public void bindsDigestToItsOwnVersion() {
        String entry = """
                {"packageName":"test.fixture.app","name":"Fixture","category":"tools","publisher":"Fixture",
                "sourceType":"direct","sourceUrl":"https://example.org/app.apk","versionName":"1",
                "versionCode":1,"certificates":["%s"],"verifiedAt":"2026-01-01T00:00:00Z",
                "artifact":{"versionCode":%d,"sizeBytes":100,"sha256":"%s"}}
                """;
        String digest = "ab".repeat(32);
        assertEquals(1L, Catalog.parse(EMPTY.replace("[]", "[" + entry.formatted(digest, 1, digest) + "]"))
                .apps().get(0).artifact().versionCode());
        assertThrows(IllegalArgumentException.class,
                () -> Catalog.parse(EMPTY.replace("[]", "[" + entry.formatted(digest, 2, digest) + "]")));
    }
}
