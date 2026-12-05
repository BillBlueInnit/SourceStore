package org.sourcestore.android;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

final class PmSessions {
    private static final Pattern SESSION = Pattern.compile("Success: created install session \\[([0-9]+)\\]");
    private static final long MAX_BYTES = 2L * 1024 * 1024 * 1024;
    private static final long MAX_PART = 1024L * 1024 * 1024;

    static void install(boolean su, int userId, List<InputStream> parts, long[] sizes) throws Exception {
        if (userId < 0 || userId > 99_999 || parts.isEmpty() || parts.size() > 256 || parts.size() != sizes.length) {
            throw new IOException(UiText.get(R.string.copy_invalid_privileged_install_session_parame_486, "特权安装会话参数无效"));
        }
        long bytes = 0;
        for (long size : sizes) {
            if (size <= 0 || size > MAX_PART || size > MAX_BYTES - bytes) throw new IOException(UiText.get(R.string.copy_install_group_size_limit_exceeded_249, "安装组大小超限"));
            bytes += size;
        }
        if (su && !run(List.of("/system/bin/id", "-u"), true, null, 0, 20).trim().equals("0")) {
            throw new IOException(UiText.get(R.string.copy_valid_root_permission_not_granted_on_devi_559, "设备未授予有效 Root 权限"));
        }
        String opened = pm(su, null, 0, 30, "install-create", "-r", "--user", Integer.toString(userId),
                "-S", Long.toString(bytes));
        var match = SESSION.matcher(opened);
        if (!match.find()) throw new IOException(UiText.get(R.string.copy_system_did_not_return_an_install_session_534, "系统未返回安装会话 ID · ") + opened);
        String session = Integer.toString(Integer.parseInt(match.group(1)));
        boolean committed = false;
        try {
            for (int i = 0; i < parts.size(); i++) {
                String name = i == 0 ? "base.apk" : "part_" + i + ".apk";
                String written = pm(su, parts.get(i), sizes[i], 120, "install-write", "-S", Long.toString(sizes[i]),
                        session, name, "-");
                requireSuccess(written);
            }
            requireSuccess(pm(su, null, 0, 90, "install-commit", session));
            committed = true;
        } finally {
            if (!committed) {
                try {
                    pm(su, null, 0, 15, "install-abandon", session);
                } catch (Exception ignored) {
                    // Android may already have closed the failed session.
                }
            }
        }
    }

    private static void requireSuccess(String result) throws IOException {
        if (Arrays.stream(result.split("\\R")).noneMatch(line -> line.equals("Success") || line.startsWith("Success:"))) {
            throw new IOException(UiText.get(R.string.copy_android_install_service_rejected_request_59, "Android 安装服务拒绝请求 · ") + result);
        }
    }

    private static String pm(boolean root, InputStream bytes, long size, int timeout, String... args) throws Exception {
        var command = new ArrayList<String>();
        command.add("/system/bin/pm");
        command.addAll(Arrays.asList(args));
        return run(command, root, bytes, size, timeout);
    }

    private static String run(List<String> command, boolean root, InputStream bytes, long size, int timeout)
            throws Exception {
        // Root mode permits only fixed commands, numeric IDs and generated filenames.
        if (command.stream().anyMatch(arg -> !arg.matches("[A-Za-z0-9_./-]+"))) {
            throw new IOException(UiText.get(R.string.copy_invalid_install_command_arguments_602, "非法安装命令参数"));
        }
        var child = new ProcessBuilder(root ? List.of("su", "-c", String.join(" ", command)) : command)
                .redirectErrorStream(true).start();
        var tasks = Executors.newScheduledThreadPool(2);
        try {
            var deadline = tasks.schedule(child::destroyForcibly, timeout, TimeUnit.SECONDS);
            var output = tasks.submit(() -> {
                try (var in = child.getInputStream(); var shown = new ByteArrayOutputStream()) {
                    byte[] block = new byte[2048];
                    for (int count; (count = in.read(block)) != -1;) {
                        int read = Math.min(8192 - shown.size(), count);
                        if (read > 0) shown.write(block, 0, read);
                    }
                    return new String(shown.toByteArray(), StandardCharsets.UTF_8).trim();
                }
            });
            try (var sink = child.getOutputStream()) {
                if (bytes != null) {
                    byte[] block = new byte[64 * 1024];
                    long written = 0;
                    for (int count; (count = bytes.read(block)) != -1;) {
                        if (Thread.currentThread().isInterrupted() || deadline.isDone()) throw new IOException(UiText.get(R.string.copy_installation_transfer_canceled_or_timed_o_230, "安装传输已取消或超时"));
                        written += count;
                        if (written > size) throw new IOException(UiText.get(R.string.copy_apk_is_larger_than_declared_size_32, "APK 大于已申报的大小"));
                        sink.write(block, 0, count);
                    }
                    if (written != size) throw new IOException(UiText.get(R.string.copy_incomplete_apk_stream_35, "APK 流不完整"));
                }
            }
            int exit = child.waitFor();
            String result = output.get(5, TimeUnit.SECONDS);
            if (deadline.isDone()) throw new IOException(UiText.get(R.string.copy_system_install_call_timed_out_525, "系统安装调用超时"));
            if (exit != 0) throw new IOException(UiText.get(R.string.copy_android_install_service_returned_error_60, "Android 安装服务返回错误 · ") + result);
            return result;
        } finally {
            child.destroyForcibly();
            tasks.shutdownNow();
        }
    }
}
