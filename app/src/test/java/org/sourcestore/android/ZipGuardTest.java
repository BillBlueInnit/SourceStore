package org.sourcestore.android;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public class ZipGuardTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void safePathsRemainInsideRoot() throws IOException {
        var root = temp.getRoot().getCanonicalFile();
        assertEquals(root.toPath().resolve("one").resolve("base.apk").toFile(), ZipGuard.within(root, "one/base.apk"));
    }

    @Test public void rejectsTraversalAndAbsolutePaths() {
        for (String unsafe : new String[]{"../outside.apk", "split/../../out.apk", "/root.apk",
                "C:/outside.apk", "\\\\server\\share\\out.apk", "inside\\..\\out.apk"}) {
            assertThrows(unsafe, IOException.class, () -> ZipGuard.within(temp.getRoot(), unsafe));
        }
    }

    @Test public void rejectsCaseFoldedDuplicatesAndFileDirectoryCollision() throws IOException {
        for (String[] invalid : new String[][]{{"base.apk", "BASE.apk"}, {"splits", "splits/config.apk"}}) {
            var archive = temp.newFile();
            try (var out = new ZipOutputStream(Files.newOutputStream(archive.toPath()))) {
                for (String item : invalid) {
                    out.putNextEntry(new ZipEntry(item));
                    out.write(1);
                    out.closeEntry();
                }
            }
            try (var zip = new ZipFile(archive)) {
                assertThrows(IOException.class, () -> ZipGuard.index(zip));
            }
        }
    }

    @Test public void rejectsTooManyEntries() throws IOException {
        var archive = temp.newFile();
        try (var out = new ZipOutputStream(Files.newOutputStream(archive.toPath()))) {
            for (int i = 0; i <= ZipGuard.MAX_ENTRIES; i++) {
                out.putNextEntry(new ZipEntry("entry-" + i));
                out.closeEntry();
            }
        }
        try (var zip = new ZipFile(archive)) {
            assertThrows(IOException.class, () -> ZipGuard.index(zip));
        }
    }
}
