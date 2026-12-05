package org.sourcestore.android;

import org.junit.Test;

import static org.junit.Assert.*;

public class ApkNativeAbiTest {
    @Test public void countsOnlyPlatformNativeLibraryEntries() {
        assertEquals("arm64-v8a", ApkManifest.nativeAbi("lib/arm64-v8a/libmedia.so"));
        assertEquals("armeabi-v7a", ApkManifest.nativeAbi("lib/armeabi-v7a/libmedia.so"));
        assertNull(ApkManifest.nativeAbi("lib/metadata/libmedia.so"));
        assertNull(ApkManifest.nativeAbi("lib/arm64-v8a/nested/libmedia.so"));
        assertNull(ApkManifest.nativeAbi("assets/arm64-v8a/libmedia.so"));
        assertNull(ApkManifest.nativeAbi("lib/arm64-v8a/metadata.so"));
    }
}
