package org.sourcestore.android;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class ZipGuard {
    static final long MAX_EXPANDED = 2L * 1024 * 1024 * 1024;
    static final int MAX_ENTRIES = 1_024;

    static String path(String raw) throws IOException {
        if (raw == null || raw.isEmpty() || raw.length() > 512 || raw.startsWith("/")
                || raw.contains("\\") || raw.contains(":") || raw.chars().anyMatch(Character::isISOControl)) {
            throw new IOException(UiText.get(R.string.copy_archive_contains_absolute_or_invalid_path_319, "归档含绝对路径或非法路径"));
        }
        String value = raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
        for (String part : value.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.endsWith(".") || part.endsWith(" ")) {
                throw new IOException(UiText.get(R.string.copy_unsafe_archive_path_323, "归档路径不安全"));
            }
        }
        return value;
    }

    static File within(File root, String name) throws IOException {
        File dest = new File(root, path(name)).getCanonicalFile();
        if (!dest.toPath().startsWith(root.getCanonicalFile().toPath())) throw new IOException(UiText.get(R.string.copy_archive_path_escapes_target_directory_324, "归档路径越界"));
        return dest;
    }

    static Map<String, ZipEntry> index(ZipFile zip) throws IOException {
        if (zip.size() < 1 || zip.size() > MAX_ENTRIES) throw new IOException(UiText.get(R.string.copy_archive_entry_count_limit_exceeded_321, "归档条目数量超限"));
        var actual = new LinkedHashMap<String, ZipEntry>();
        var names = new LinkedHashMap<String, ZipEntry>();
        var entries = zip.entries();
        long total = 0;
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String name = path(entry.getName());
            if (names.putIfAbsent(name.toLowerCase(Locale.ROOT), entry) != null) throw new IOException(UiText.get(R.string.copy_duplicate_archive_path_325, "归档路径重复"));
            if (entry.getSize() < 0 || entry.getSize() > MAX_EXPANDED - total) throw new IOException(UiText.get(R.string.copy_unpacked_archive_size_limit_exceeded_322, "归档解包体积超限"));
            total += entry.getSize();
            actual.put(name, entry);
        }
        for (String name : names.keySet()) {
            for (int slash = name.indexOf('/'); slash >= 0; slash = name.indexOf('/', slash + 1)) {
                ZipEntry parent = names.get(name.substring(0, slash));
                if (parent != null && !parent.isDirectory()) throw new IOException(UiText.get(R.string.copy_archive_file_conflicts_with_directory_320, "归档文件与目录冲突"));
            }
        }
        return actual;
    }
}
