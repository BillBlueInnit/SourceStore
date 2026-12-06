package org.sourcestore.android;

import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SourcePreferenceTest {
    @Test public void choosesVivoAtSameTrustedVersionWithoutRollingBackUpdates() {
        var tencent = app("tencent", 10, "a");
        var vivo = app("vivo", 10, "a");
        var newerTencent = app("tencent", 11, "a");
        assertSame(vivo, StoreRepository.mergeBuiltInApp(tencent, vivo));
        assertSame(vivo, StoreRepository.mergeBuiltInApp(vivo, tencent));
        assertSame(newerTencent, StoreRepository.mergeBuiltInApp(vivo, newerTencent));
        assertSame(newerTencent, StoreRepository.mergeBuiltInApp(newerTencent, vivo));
        assertSame(vivo, StoreRepository.mergeBuiltInApp(vivo, app("tencent", 12, "b")));
    }

    @Test public void builtInGamesRequireAnIdenticalBundledOfficialChannel() {
        var official = app("direct", 10, "a", "games");
        assertTrue(StoreRepository.allowsBuiltInGame(app("direct", 11, "a", "games"), official));
        assertFalse(StoreRepository.allowsBuiltInGame(app("vivo", 11, "a", "games"), official));
        assertFalse(StoreRepository.allowsBuiltInGame(app("tencent", 11, "a", "tools"), official));
        assertFalse(StoreRepository.allowsBuiltInGame(app("tencent", 10, "a", "游戏与社区"), null));
        assertFalse(StoreRepository.allowsBuiltInGame(app("direct", 11, "b", "Games & Community"), official));
        assertFalse(StoreRepository.allowsBuiltInGame(official, null));
    }

    private Catalog.App app(String source, long code, String fingerprint) {
        return app(source, code, fingerprint, "tools");
    }

    private Catalog.App app(String source, long code, String fingerprint, String category) {
        return new Catalog.App("test.package", "App", category, "Publisher", source,
                "https://example.org/" + source, "1.0", code, List.of(fingerprint.repeat(64)), "", "", null, null);
    }
}
