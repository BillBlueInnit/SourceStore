package org.sourcestore.android;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

final class RootFiles {
    private static final Set<String> TYPES = Set.of("apk", "apks", "xapk", "apkm");
    private static final int MAX_ENTRIES = 3_000;
    private static final int MAX_LIST = 2_000_000;
    record FileEntry(String root, String path, String name) {}
    record Scan(List<FileEntry> files, boolean truncated) {}

    @FunctionalInterface interface RootReader<T> { T read(InputStream stream) throws Exception; }

    private static volatile Boolean rootAvailable;

    static boolean hasRoot() {
        Boolean cached = rootAvailable;
        if (cached != null) return cached;
        try {
            Process p = new ProcessBuilder("su", "-c", "/system/bin/id -u")
                    .redirectErrorStream(true).start();
            p.getOutputStream().close();
            boolean finished = p.waitFor(5, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                rootAvailable = false;
                return false;
            }
            var buf = new ByteArrayOutputStream();
            byte[] tmp = new byte[256];
            try (InputStream in = p.getInputStream()) {
                for (int n; (n = in.read(tmp)) != -1;) buf.write(tmp, 0, n);
            }
            String out = new String(buf.toByteArray(), StandardCharsets.UTF_8).trim();
            boolean ok = p.exitValue() == 0 && "0".equals(out);
            rootAvailable = ok;
            return ok;
        } catch (Exception ignored) {
            rootAvailable = false;
            return false;
        }
    }

    static void clearRootCache() { rootAvailable = null; }

    static String uninstallPackage(String packageName, boolean systemApp, Network.Transfer transfer) throws Exception {
        if (!Catalog.packageName(packageName)) throw new IOException(UiText.get(R.string.copy_invalid_package_name_188, "包名无效"));
        String cmd = systemApp
                ? "/system/bin/pm uninstall --user 0 " + quote(packageName)
                : "/system/bin/pm uninstall " + quote(packageName);
        String out = run(cmd, transfer, 30, stream -> {
            var buf = new ByteArrayOutputStream();
            Network.copy(stream, buf, 4_096, transfer, -1);
            return new String(buf.toByteArray(), StandardCharsets.UTF_8).trim();
        });
        if (!out.contains("Success")) {
            throw new IOException(out.isEmpty() ? UiText.get(R.string.copy_root_uninstall_failed_72, "Root 卸载失败") : out);
        }
        return out;
    }

    static Scan scan(String directory, Network.Transfer transfer) throws Exception {
        directory = directory.replaceAll("/+$", "");
        if (!(directory.equals("/sdcard") || directory.startsWith("/sdcard/") || isStorage(directory)) || directory.length() > 1_024
                || !safePath(directory)) {
            throw new IOException(UiText.get(R.string.copy_enter_an_absolute_directory_in_shared_sto_579, "请输入共享存储中的绝对目录，如 /sdcard"));
        }
        String canonical = run("/system/bin/readlink -f " + quote(directory), transfer, 20, stream -> {
            var output = new ByteArrayOutputStream();
            Network.copy(stream, output, 1_024, transfer, -1);
            return new String(output.toByteArray(), StandardCharsets.UTF_8).trim();
        });
        if (!isStorage(canonical) || !safePath(canonical)) throw new IOException(UiText.get(R.string.copy_this_path_is_not_within_shared_storage_570, "该路径不在共享存储内"));
        String find = "/system/bin/find " + quote(canonical)
                + " -maxdepth 10 -type f \\( -iname '*.apk' -o -iname '*.apks' -o -iname '*.xapk' -o -iname '*.apkm' \\) -print0";
        return run(find, transfer, 60, stream -> {
            var entries = new ArrayList<FileEntry>();
            var path = new ByteArrayOutputStream();
            int count = 0;
            boolean truncated = false;
            try (var buffered = new BufferedInputStream(stream)) {
                for (int value; (value = buffered.read()) != -1;) {
                    transfer.ensureActive();
                    if (++count > MAX_LIST) throw new IOException(UiText.get(R.string.copy_scan_list_exceeded_size_limit_please_choo_338, "扫描列表超过大小上限，请选择较小的目录"));
                    if (value != 0) {
                        path.write(value);
                        continue;
                    }
                    String name = new String(path.toByteArray(), StandardCharsets.UTF_8);
                    path.reset();
                    if (!safePath(name) || !under(canonical, name)) continue;
                    String filename = name.substring(name.lastIndexOf('/') + 1);
                    if (!TYPES.contains(LocalFiles.extension(filename))) continue;
                    if (entries.size() == MAX_ENTRIES) {
                        truncated = true;
                        continue;
                    }
                    entries.add(new FileEntry(canonical, name, filename));
                }
            }
            entries.sort(Comparator.comparing(FileEntry::name, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(FileEntry::path));
            return new Scan(List.copyOf(entries), truncated);
        });
    }

    static <T> T read(FileEntry entry, Network.Transfer transfer, RootReader<T> reader) throws Exception {
        return run(selectedFile(entry) + "exec /system/bin/cat \"$p\"", transfer, 180, reader);
    }

    static void delete(FileEntry entry, Network.Transfer transfer) throws Exception {
        run(selectedFile(entry) + "exec /system/bin/rm -- \"$p\"", transfer, 20, stream -> null);
    }

    private static String selectedFile(FileEntry entry) throws IOException {
        if (!isStorage(entry.root()) || !safePath(entry.root()) || !safePath(entry.path())
                || !under(entry.root(), entry.path()) || !TYPES.contains(LocalFiles.extension(entry.name()))) {
            throw new IOException(UiText.get(R.string.copy_file_is_outside_the_authorized_scope_of_t_368, "文件已超出本次扫描授权范围"));
        }
        // Resolve again after selection, and require a regular file beneath the chosen directory.
        return "[ ! -L " + quote(entry.path()) + " ] || exit 65; p=$(/system/bin/readlink -f " + quote(entry.path()) + ") || exit 65; "
                + "case \"$p\" in " + quote(entry.root() + "/") + "*) ;; *) exit 65;; esac; "
                + "[ -f \"$p\" ] || exit 65; ";
    }

    private static boolean isStorage(String path) {
        return path.startsWith("/storage/") || path.startsWith("/mnt/media_rw/") || path.startsWith("/data/media/");
    }

    private static boolean under(String root, String path) { return path.startsWith(root + "/"); }

    private static boolean safePath(String path) {
        String clean = new File(path).toPath().normalize().toString();
        return clean.equals(path) && path.chars().noneMatch(Character::isISOControl);
    }

    private static String quote(String value) { return "'" + value.replace("'", "'\"'\"'") + "'"; }

    private static <T> T run(String command, Network.Transfer transfer, int seconds, RootReader<T> reader) throws Exception {
        transfer.ensureActive();
        Process process;
        try {
            process = new ProcessBuilder("su", "-c", "[ \"$(/system/bin/id -u)\" = 0 ] || exit 64; " + command)
                    .redirectError(new File("/dev/null")).start();
        } catch (IOException error) {
            throw new IOException(UiText.get(R.string.copy_root_is_not_available_on_this_device_you_560, "设备未提供 Root，仍可使用系统文件选择器授权目录"), error);
        }
        var monitor = Executors.newSingleThreadScheduledExecutor();
        var expired = new AtomicBoolean();
        try {
            monitor.schedule(() -> {
                expired.set(true);
                process.destroyForcibly();
            }, seconds, TimeUnit.SECONDS);
            monitor.scheduleAtFixedRate(() -> {
                if (transfer.cancelled()) process.destroyForcibly();
            }, 200, 200, TimeUnit.MILLISECONDS);
            process.getOutputStream().close();
            T result;
            try (InputStream stream = process.getInputStream()) {
                result = reader.read(stream);
            }
            int status = process.waitFor();
            transfer.ensureActive();
            if (expired.get()) throw new IOException(UiText.get(R.string.copy_root_read_timed_out_check_authorization_o_75, "Root 读取超时，请检查授权或选择较小的目录"));
            if (status == 64 || status == 1) throw new IOException(UiText.get(R.string.copy_root_not_authorized_or_directory_unreadab_74, "Root 未授权或目录不可读取"));
            if (status != 0) throw new IOException(UiText.get(R.string.copy_path_moved_unreadable_or_outside_the_auth_584, "路径已移动、不可读取或超出授权目录"));
            return result;
        } finally {
            monitor.shutdownNow();
            process.destroyForcibly();
        }
    }
}
