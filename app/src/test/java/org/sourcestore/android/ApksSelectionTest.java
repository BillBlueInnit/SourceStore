package org.sourcestore.android;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class ApksSelectionTest {
    private static SplitSelector.Device device(String... abis) {
        return new SplitSelector.Device(List.of(abis), 35, 420, Set.of("zh", "en"));
    }

    @Test public void bundleToolSelectsEachDevicesAbiAndLeavesOtherVariantOut() throws IOException {
        byte[] fixture = toc(true);
        var arm = BundleToc.select(fixture, device("arm64-v8a", "armeabi-v7a"));
        var x86 = BundleToc.select(fixture, device("x86_64"));
        assertEquals("test.fixture.app", arm.packageName());
        assertEquals(List.of("splits/base.apk", "splits/arm64.apk"), paths(arm));
        assertEquals(List.of("splits/base.apk", "splits/x86_64.apk"), paths(x86));
    }

    @Test public void bundleToolRejectsMissingBaseAndNoMatchingVariant() {
        assertTrue(assertThrows(IOException.class, () -> BundleToc.select(toc(false), device("x86_64")))
                .getMessage().contains("base"));
        assertTrue(assertThrows(IOException.class, () -> BundleToc.select(toc(true), device("riscv64")))
                .getMessage().contains("ABI"));
    }

    @Test public void signedManifestSelectionRequiresOwnerAndRequiredSplitTypes() throws IOException {
        var base = manifest("", "", Set.of("base__abi"), Set.of(), Set.of(), true);
        var arm = manifest("config.arm64_v8a", "", Set.of(), Set.of("base__abi"), Set.of("arm64-v8a"), false);
        var x86 = manifest("config.x86_64", "", Set.of(), Set.of("base__abi"), Set.of("x86_64"), false);
        assertEquals(List.of("base", "arm"), SplitSelector.select(Map.of("base", base, "arm", arm, "x86", x86),
                device("arm64-v8a"), false));
        assertEquals(List.of("base", "x86"), SplitSelector.select(Map.of("base", base, "arm", arm, "x86", x86),
                device("x86_64"), false));
        assertThrows(IOException.class, () -> SplitSelector.select(Map.of("base", base, "arm", arm), device("x86"), false));
        assertThrows(IOException.class, () -> SplitSelector.select(Map.of("arm", arm), device("arm64-v8a"), false));
        assertThrows(IOException.class, () -> SplitSelector.select(Map.of("base", base, "base2", base), device("x86"), true));
        assertThrows(IOException.class, () -> SplitSelector.select(Map.of("base", base,
                "config", manifest("tool.config.arm64_v8a", "tool", Set.of(), Set.of("base__abi"),
                        Set.of("arm64-v8a"), false)), device("arm64-v8a"), false));
    }

    @Test public void standaloneApkIsAcceptedWhenTargetMatches() throws IOException {
        byte[] standalone = fields(text(2, "universal.apk"), msg(4, new byte[0]));
        byte[] variant = fields(msg(2, fields(msg(1, text(1, "base")), msg(2, standalone))));
        var result = BundleToc.select(msg(1, variant), device("x86_64"));
        assertEquals(List.of("universal.apk"), paths(result));
        assertTrue(result.items().get(0).base());
    }

    private static SplitSelector.Manifest manifest(String id, String owner, Set<String> needs,
                                                    Set<String> provides, Set<String> abis, boolean required) {
        return new SplitSelector.Manifest(id, owner, false, required, Set.of(), needs, provides, abis, 26);
    }

    private static List<String> paths(BundleToc.Selection result) {
        return result.items().stream().map(BundleToc.Item::path).toList();
    }

    private static byte[] toc(boolean hasBase) {
        return fields(msg(1, variant(3, 5, "arm64", "config.arm64_v8a", hasBase)),
                msg(1, variant(5, 3, "x86_64", "config.x86_64", hasBase)), text(4, "test.fixture.app"));
    }

    private static byte[] variant(int abi, int alternative, String filename, String id, boolean hasBase) {
        byte[] cpu = fields(msg(1, integer(1, abi)), msg(2, integer(1, alternative)));
        byte[] desc = fields(text(2, "splits/" + filename + ".apk"), msg(3, text(1, id)));
        byte[] base = fields(text(2, "splits/base.apk"), msg(3, integer(2, 1)));
        byte[] module = fields(msg(1, text(1, "base")), msg(2, desc),
                hasBase ? msg(2, base) : new byte[0]);
        return fields(msg(1, msg(2, cpu)), msg(2, module), integer(3, abi));
    }

    private static byte[] text(int field, String text) {
        return msg(field, text.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] integer(int field, int value) {
        return fields(varint(field << 3), varint(value));
    }

    private static byte[] msg(int field, byte[] data) {
        return fields(varint((field << 3) | 2), varint(data.length), data);
    }

    private static byte[] varint(int value) {
        var out = new ByteArrayOutputStream();
        while (value > 127) {
            out.write(value & 127 | 128);
            value >>>= 7;
        }
        out.write(value);
        return out.toByteArray();
    }

    private static byte[] fields(byte[]... parts) {
        var output = new ByteArrayOutputStream();
        for (byte[] part : parts) output.writeBytes(part);
        return output.toByteArray();
    }
}
