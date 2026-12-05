package org.sourcestore.android;

import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertSame;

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

    private Catalog.App app(String source, long code, String fingerprint) {
        return new Catalog.App("test.package", "App", "tools", "Publisher", source,
                "https://example.org/" + source, "1.0", code, List.of(fingerprint.repeat(64)), "", "", null, null);
    }
}
