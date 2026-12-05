package org.sourcestore.android;

import java.util.List;
import org.junit.Test;

import static org.junit.Assert.*;

public class AbiAlternatesTest {
    @Test public void prefersTheVerifiedBilibiliAlternateOnAnArm64OnlyDevice() {
        var primary = app("tencent", "d59f742bf61276c53eb62db06b56db6cf905a808137a6ae42f1bd460e1eb8fa6");
        var alternate = app("vivo", "5507c9ca0b544aa869c7db6da97f1c7e9a3151acdf6162147ac699b04d97f35c");
        assertTrue(AbiAlternates.preferKnownCompatible(primary, alternate, List.of("arm64-v8a")));
        assertFalse(AbiAlternates.preferKnownCompatible(primary, alternate, List.of("arm64-v8a", "armeabi-v7a")));
        assertFalse(AbiAlternates.preferKnownCompatible(app("tencent", "different-version"), alternate, List.of("arm64-v8a")));
        assertFalse(AbiAlternates.preferKnownCompatible(primary, null, List.of("arm64-v8a")));
    }

    private Catalog.App app(String source, String sha) {
        return new Catalog.App("tv.danmaku.bili", "Bilibili", "video", "Bilibili", source, "", "9.22.0",
                9220300, List.of(), "", "", new Catalog.Artifact(9220300, sha, 1), null);
    }
}
