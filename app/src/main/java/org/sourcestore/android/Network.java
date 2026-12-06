package org.sourcestore.android;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import okhttp3.Call;
import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

final class Network {
    static final long MAX_APK = 1024L * 1024 * 1024;
    static final int DEFAULT_GAME_APK_GIB = 3;
    static final int MAX_GAME_APK_GIB = 4;
    static final Set<Integer> REDIRECT = Set.of(301, 302, 303, 307, 308);
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final OkHttpClient HTTP = createClient();

    private static OkHttpClient createClient() {
        var dispatcher = new okhttp3.Dispatcher();
        dispatcher.setMaxRequests(32);
        dispatcher.setMaxRequestsPerHost(16);
        return new OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(new okhttp3.ConnectionPool(16, 5, java.util.concurrent.TimeUnit.MINUTES))
                .followRedirects(false).followSslRedirects(false).dns(Network::publicDns)
                .connectTimeout(Duration.ofSeconds(15)).readTimeout(Duration.ofSeconds(25))
                .callTimeout(Duration.ofMinutes(8)).build();
    }

    static final class Transfer {
        interface Progress { void onBytes(long done, long total); }
        private volatile boolean cancelled;
        private boolean committing;
        private Call active;
        final Progress progress;

        Transfer(Progress progress) { this.progress = progress; }

        synchronized void start(Call call) throws IOException {
            ensureActive();
            active = call;
        }

        synchronized boolean cancel() {
            if (committing) return false;
            cancelled = true;
            if (active != null) active.cancel();
            return true;
        }

        synchronized void beginCommit() throws IOException {
            ensureActive();
            committing = true;
        }

        void ensureActive() throws InterruptedIOException {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException(UiText.get(R.string.copy_operation_canceled_359, "操作已取消"));
        }

        boolean cancelled() { return cancelled; }
    }

    static boolean online(Context context) {
        var cm = context.getSystemService(ConnectivityManager.class);
        var capabilities = cm.getNetworkCapabilities(cm.getActiveNetwork());
        return capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    static HttpUrl https(String value) {
        return https(value, false);
    }

    private static HttpUrl https(String value, boolean allowEdgePort) {
        HttpUrl parsed = HttpUrl.parse(value);
        boolean portAllowed = parsed != null && (parsed.port() == 443
                || allowEdgePort && parsed.host().toLowerCase(java.util.Locale.ROOT).endsWith(".rdt.tfogc.com")
                && parsed.port() >= 1024 && parsed.port() <= 65535);
        if (parsed == null || !parsed.isHttps() || !portAllowed || parsed.host().indexOf('.') < 0
                || !parsed.username().isEmpty() || !parsed.password().isEmpty() || parsed.fragment() != null
                || value.indexOf('\\') >= 0 || value.chars().anyMatch(c -> c <= 32 || c == 127)
                || value.indexOf('@', "https://".length()) >= 0 && value.substring("https://".length()).split("/", 2)[0].contains("@")
                || parsed.host().endsWith(".localhost") || parsed.host().endsWith(".local")) {
            throw new IllegalArgumentException(UiText.get(R.string.copy_requires_a_public_https_url_without_crede_600, "需要无凭据的公开 HTTPS 地址"));
        }
        return parsed;
    }

    private static List<InetAddress> publicDns(String host) throws UnknownHostException {
        var addresses = Dns.SYSTEM.lookup(host);
        for (InetAddress ip : addresses) {
            byte[] raw = ip.getAddress();
            int first = raw[0] & 255;
            int second = raw[1] & 255;
            boolean special = raw.length == 4
                    ? first == 0 || first >= 224 || first == 100 && second >= 64 && second <= 127
                    : (first & 0xe0) != 0x20;
            if (special || ip.isAnyLocalAddress() || ip.isLoopbackAddress() || ip.isLinkLocalAddress()
                    || ip.isSiteLocalAddress() || ip.isMulticastAddress()) {
                throw new UnknownHostException(UiText.get(R.string.copy_source_resolved_to_a_non_public_address_425, "来源解析到非公网地址"));
            }
        }
        return addresses;
    }

    private static Response once(HttpUrl url, Transfer transfer, String userAgent) throws IOException {
        return once(url, transfer, userAgent, false);
    }

    private static Response once(HttpUrl url, Transfer transfer, String userAgent, boolean largeGame) throws IOException {
        // Reject IP literals because OkHttp may skip a DNS callback for them.
        if (url.host().matches("[0-9.]+") || url.host().contains(":")) {
            throw new IOException(UiText.get(R.string.copy_source_must_use_a_public_domain_430, "来源需使用公开域名"));
        }
        var request = new Request.Builder().url(url)
                .header("User-Agent", userAgent).header("Accept-Encoding", "identity").build();
        var call = HTTP.newCall(request);
        if (largeGame) call.timeout().timeout(25, java.util.concurrent.TimeUnit.MINUTES);
        transfer.start(call);
        return call.execute();
    }

    static String redirect(String value, Transfer transfer) throws IOException {
        HttpUrl url = https(value);
        try (Response response = once(url, transfer, "SourceStore/0.1")) {
            String location = response.header("Location");
            if (!REDIRECT.contains(response.code()) || location == null) {
                throw new IOException(UiText.get(R.string.copy_vivo_download_api_did_not_return_a_valid_120, "vivo 下载接口未返回有效跳转，HTTP ") + response.code());
            }
            HttpUrl next = url.resolve(location);
            if (next == null) throw new IOException(UiText.get(R.string.copy_invalid_vivo_download_redirect_format_121, "vivo 下载跳转格式无效"));
            return next.toString();
        }
    }

    static Response open(String value, Predicate<String> allowed, Transfer transfer, String userAgent) throws IOException {
        return open(value, allowed, transfer, userAgent, false);
    }

    static Response open(String value, Predicate<String> allowed, Transfer transfer, String userAgent,
                         boolean largeGame) throws IOException {
        HttpUrl url = https(value);
        for (int i = 0; i <= 6; i++) {
            if (!allowed.test(url.host())) throw new IOException(UiText.get(R.string.copy_redirect_exceeds_allowed_source_scope_585, "跳转超出来源允许范围"));
            Response response = once(url, transfer, userAgent, largeGame);
            if (response.code() == 200) return response;
            try (response) {
                String location = response.header("Location");
                if (!REDIRECT.contains(response.code()) || location == null) {
                    throw new IOException(UiText.get(R.string.copy_source_returned_http_428, "来源返回 HTTP ") + response.code());
                }
                var next = url.resolve(location);
                if (next == null) throw new IOException(UiText.get(R.string.copy_invalid_source_redirect_url_426, "来源跳转地址无效"));
                url = https(next.toString(), true);
            }
        }
        throw new IOException(UiText.get(R.string.copy_too_many_source_redirects_427, "来源跳转次数过多"));
    }

    static byte[] bytes(String url, Predicate<String> allowed, Transfer transfer, String agent, int limit)
            throws IOException {
        try (Response response = open(url, allowed, transfer, agent);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var body = response.body();
            if (body == null || body.contentLength() > limit) throw new IOException(UiText.get(R.string.copy_response_too_large_or_empty_218, "响应过大或为空"));
            copy(body.byteStream(), output, limit, transfer, -1, false);
            return output.toByteArray();
        }
    }

    static byte[] postJson(String value, String payload, Predicate<String> allowed, Transfer transfer, String agent,
                           int limit) throws IOException {
        HttpUrl url = https(value);
        if (!allowed.test(url.host())) throw new IOException(UiText.get(R.string.copy_request_exceeds_allowed_source_scope_577, "请求超出来源允许范围"));
        if (url.host().matches("[0-9.]+") || url.host().contains(":")) {
            throw new IOException(UiText.get(R.string.copy_source_must_use_a_public_domain_430, "来源需使用公开域名"));
        }
        var request = new Request.Builder().url(url)
                .header("User-Agent", agent).header("Accept-Encoding", "identity")
                .post(RequestBody.create(payload, JSON)).build();
        var call = HTTP.newCall(request);
        transfer.start(call);
        try (Response response = call.execute(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (response.code() != 200) throw new IOException(UiText.get(R.string.copy_source_returned_http_428, "来源返回 HTTP ") + response.code());
            var body = response.body();
            if (body == null || body.contentLength() > limit) throw new IOException(UiText.get(R.string.copy_response_too_large_or_empty_218, "响应过大或为空"));
            copy(body.byteStream(), output, limit, transfer, -1, false);
            return output.toByteArray();
        }
    }

    static long copy(InputStream in, OutputStream out, long limit, Transfer transfer, long length) throws IOException {
        return copy(in, out, limit, transfer, length, true);
    }

    private static long copy(InputStream in, OutputStream out, long limit, Transfer transfer, long length,
                             boolean reportProgress) throws IOException {
        long total = 0;
        byte[] buffer = new byte[64 * 1024];
        long reported = 0;
        for (int read; (read = in.read(buffer)) != -1;) {
            transfer.ensureActive();
            total += read;
            if (total > limit) throw new IOException(UiText.get(R.string.copy_file_exceeds_size_limit_372, "文件超过大小限制"));
            out.write(buffer, 0, read);
            long now = android.os.SystemClock.elapsedRealtime();
            if (reportProgress && transfer.progress != null && (now - reported >= 180 || total == length)) {
                transfer.progress.onBytes(total, length);
                reported = now;
            }
        }
        transfer.ensureActive();
        if (length >= 0 && total != length) throw new IOException(UiText.get(R.string.copy_downloaded_file_is_incomplete_137, "下载文件不完整"));
        return total;
    }
}
