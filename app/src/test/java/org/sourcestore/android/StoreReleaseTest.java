package org.sourcestore.android;

import org.junit.Test;

import static org.junit.Assert.*;

public class StoreReleaseTest {
    @Test public void comparesGitHubReleaseVersionsNumerically() {
        assertTrue(StoreRelease.compare("v0.10.0", "0.9.9") > 0);
        assertTrue(StoreRelease.compare("v0.2.1", "0.3.0") < 0);
        assertEquals(0, StoreRelease.compare("v1.2.3", "1.2.3+build"));
    }

    @Test public void rejectsUnknownOrPrereleaseTags() {
        assertThrows(IllegalArgumentException.class, () -> StoreRelease.compare("latest", "1.2.3"));
        assertThrows(IllegalArgumentException.class, () -> StoreRelease.compare("v1.3.0-rc.1", "1.2.3"));
    }

    @Test public void formatsTransferSpeedHumanReadably() {
        assertEquals("", DownloadTasks.formatSpeed(0));
        assertEquals("", DownloadTasks.formatSpeed(512));
        assertEquals("512 KB/s", DownloadTasks.formatSpeed(512 * 1024.0));
        assertEquals("12.5 MB/s", DownloadTasks.formatSpeed(12.5 * 1048576.0));
    }
}
