package org.sourcestore.android;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class ObtainiumTest {
    private static final String ENTRY = """
            {"id":"test.fixture.legacy","name":"Legacy","author":"Sample","url":"https://example.org/legacy.apk"}
            """;

    @Test public void readsStandardV2WithSerializedSettingsAndIgnoresGlobalSettings() throws Exception {
        try (var file = getClass().getResourceAsStream("/obtainium-v2.json")) {
            assertNotNull(file);
            var preview = Obtainium.parse(new String(file.readAllBytes(), StandardCharsets.UTF_8), Map.of());
            assertEquals(2, preview.entries().size());
            assertEquals("github", preview.entries().get(0).app().sourceType());
            assertTrue(preview.entries().get(0).trackOnly());
            assertTrue(preview.entries().get(1).app().trusted());
            assertTrue(preview.warnings().stream().anyMatch(line -> line.contains("requestHeader")));
            assertTrue(preview.warnings().stream().anyMatch(line -> line.contains("超出") || line.contains("仅支持")));
        }
    }

    @Test public void readsLegacyWrappedAndBareList() {
        for (String document : List.of("[" + ENTRY + "]", "{\"apps\":[" + ENTRY + "]}",
                "{\"data\":{\"apps\":[" + ENTRY + "]}}")) {
            var result = Obtainium.parse(document, Map.of());
            assertEquals("test.fixture.legacy", result.entries().get(0).app().packageName());
            assertFalse(result.entries().get(0).app().trusted());
        }
    }

    @Test public void malformedRowsAndUnsupportedSchemaStayOut() {
        String bad = ENTRY.replace("\"name\":\"Legacy\"", "\"additionalSettings\":\"{broken\"");
        var result = Obtainium.parse("[" + bad + "," + ENTRY + ",null]", Map.of());
        assertEquals(1, result.entries().size());
        assertEquals(3, result.warnings().size());
        assertThrows(RuntimeException.class, () -> Obtainium.parse("{malformed", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> Obtainium.parse("{\"schemaVersion\":3,\"apps\":[]}", Map.of()));
    }

    @Test public void preservesExistingPinOnSamePackage() {
        var current = new Catalog.App("test.fixture.legacy", "Trusted", "test", "Sample", "direct",
                "https://example.org/legacy.apk", "1", 1, List.of("ab".repeat(32)), "", "", null, null);
        String signed = ENTRY.replace("\"name\":\"Legacy\"", "\"certificates\":[\"" + "12".repeat(32) + "\"]");
        var preview = Obtainium.parse("[" + signed + "]", Map.of(current.packageName(), current));
        assertTrue(preview.entries().isEmpty());
        assertTrue(preview.warnings().get(0).contains("证书冲突"));
    }

    @Test public void infersTencentAppStoreSource() {
        String entry = """
                [{"id":"com.tencent.mm","name":"微信","author":"腾讯","url":"https://sj.qq.com/appdetail/com.tencent.mm",
                  "categories":["社交通讯"],
                  "additionalSettings":"{\\"allowedSigningCertHashes\\":\\"%s\\"}"}]
                """.formatted("ab".repeat(32));
        var preview = Obtainium.parse(entry, Map.of());
        assertEquals(1, preview.entries().size());
        var app = preview.entries().get(0).app();
        assertEquals("tencent", app.sourceType());
        assertEquals("social", app.category());
        assertTrue(app.trusted());
        assertEquals(List.of("ab".repeat(32)), app.certificates());
    }
}
