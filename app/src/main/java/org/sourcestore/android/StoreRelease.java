package org.sourcestore.android;

import android.content.Context;
import android.content.pm.PackageInfo;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class StoreRelease {
    static final String REPOSITORY = "https://github.com/BillBlueInnit/SourceStore";
    static final String RELEASES = REPOSITORY + "/releases";
    private static final String ENDPOINT = "https://api.github.com/repos/BillBlueInnit/SourceStore/releases/latest";
    private static final Pattern STABLE = Pattern.compile("[vV]?([0-9]{1,9})\\.([0-9]{1,9})\\.([0-9]{1,9})(?:\\+[A-Za-z0-9.-]+)?");
    private static final Pattern TAG_FROM_URL = Pattern.compile("/releases/tag/([^/?#\"'\\s]+)");
    private static final Pattern APK_ASSET_HREF = Pattern.compile("href=\"(/BillBlueInnit/SourceStore/releases/download/[^\"]+\\.apk)\"");

    record Release(String version, String page, String notes, String apkUrl, String apkName,
                   long apkSize, boolean newer) {}

    static final class SignatureConflictException extends IOException {
        SignatureConflictException(String message) { super(message); }
    }

    static Release check(String installed, Network.Transfer transfer) throws IOException {
        try {
            return checkViaApi(installed, transfer);
        } catch (IOException apiError) {
            if (transfer.cancelled()) throw apiError;
            // Fallback to GitHub HTML redirect + expanded assets when API rate-limits unauthenticated clients.
            try {
                return checkViaHtml(installed, transfer);
            } catch (IOException htmlError) {
                throw apiError;
            }
        }
    }

    private static Release checkViaApi(String installed, Network.Transfer transfer) throws IOException {
        byte[] body = Network.bytes(ENDPOINT, "api.github.com"::equals, transfer, "SourceStore/0.6.0", Catalog.LIMIT);
        try {
            var data = Catalog.JSON.fromJson(new String(body, StandardCharsets.UTF_8), JsonObject.class);
            boolean stable = data != null && data.has("draft") && !data.get("draft").getAsBoolean()
                    && data.has("prerelease") && !data.get("prerelease").getAsBoolean();
            if (!stable) throw new IllegalArgumentException(UiText.get(R.string.copy_received_release_is_not_a_stable_release_363, "收到的发布不是正式版本"));
            String tag = Catalog.string(data, "tag_name");
            String link = Catalog.string(data, "html_url");
            var address = Network.https(link);
            if (!address.host().equals("github.com") || !link.startsWith(RELEASES + "/tag/")) {
                throw new IllegalArgumentException(UiText.get(R.string.copy_cannot_verify_release_url_returned_by_git_66, "GitHub 返回的版本链接无法确认"));
            }
            String notes = data.has("body") && data.get("body").isJsonPrimitive() ? data.get("body").getAsString().trim() : "";
            String apkUrl = "";
            String apkName = "";
            long apkSize = -1;
            if (data.has("assets") && data.get("assets").isJsonArray()) {
                JsonArray assets = data.getAsJsonArray("assets");
                for (JsonElement element : assets) {
                    if (!element.isJsonObject()) continue;
                    JsonObject asset = element.getAsJsonObject();
                    String name = asset.has("name") && asset.get("name").isJsonPrimitive() ? asset.get("name").getAsString() : "";
                    String url = asset.has("browser_download_url") && asset.get("browser_download_url").isJsonPrimitive()
                            ? asset.get("browser_download_url").getAsString() : "";
                    if (!name.toLowerCase(Locale.ROOT).endsWith(".apk") || url.isEmpty()) continue;
                    // Prefer release APK over debug APK if multiple exist.
                    boolean preferred = name.toLowerCase(Locale.ROOT).contains("release");
                    if (apkUrl.isEmpty() || preferred) {
                        apkUrl = url;
                        apkName = name;
                        apkSize = asset.has("size") && asset.get("size").isJsonPrimitive() ? asset.get("size").getAsLong() : -1;
                        if (preferred) break;
                    }
                }
            }
            return new Release(tag, link, notes, apkUrl, apkName, apkSize, compare(tag, installed) > 0);
        } catch (RuntimeException error) {
            throw new IOException(UiText.get(R.string.copy_unable_to_read_sourcestore_github_release_386, "无法读取 SourceStore 的 GitHub 发布版本"), error);
        }
    }

    private static Release checkViaHtml(String installed, Network.Transfer transfer) throws IOException {
        String redirected = Network.redirect(RELEASES + "/latest", transfer);
        Matcher tagMatch = TAG_FROM_URL.matcher(redirected);
        if (!tagMatch.find()) throw new IOException(UiText.get(R.string.copy_unable_to_parse_latest_github_release_tag_383, "无法解析最新 GitHub 版本标签"));
        String tag = tagMatch.group(1);
        String page = RELEASES + "/tag/" + tag;
        String apkUrl = "";
        String apkName = "";
        try {
            byte[] html = Network.bytes(RELEASES + "/expanded_assets/" + tag, "github.com"::equals,
                    transfer, "SourceStore/0.6.0", Catalog.LIMIT);
            Matcher m = APK_ASSET_HREF.matcher(new String(html, StandardCharsets.UTF_8));
            while (m.find()) {
                String path = m.group(1);
                String name = path.substring(path.lastIndexOf('/') + 1);
                boolean preferred = name.toLowerCase(Locale.ROOT).contains("release");
                if (apkUrl.isEmpty() || preferred) {
                    apkUrl = "https://github.com" + path;
                    apkName = name;
                    if (preferred) break;
                }
            }
        } catch (IOException ignored) { }
        return new Release(tag, page, "", apkUrl, apkName, -1, compare(tag, installed) > 0);
    }

    static Apks.Prepared downloadAndPrepare(Context context, Release release, Network.Transfer transfer) throws Exception {
        if (release == null || release.apkUrl().isEmpty()) {
            throw new IOException(UiText.get(R.string.copy_this_release_does_not_include_a_directly_566, "该发布版本未附带可直接下载的 APK 文件"));
        }
        File stage = Apks.newStage(context);
        try {
            File file = new File(stage, "base.apk");
            try (var response = Network.open(release.apkUrl(), StoreRelease::allowedDownloadHost, transfer, "SourceStore/0.6.0");
                 var output = Files.newOutputStream(file.toPath())) {
                var body = response.body();
                if (body == null || body.contentLength() > Network.MAX_APK) throw new IOException(UiText.get(R.string.copy_update_package_size_is_not_supported_396, "更新安装包大小不受支持"));
                Network.copy(body.byteStream(), output, Network.MAX_APK, transfer, body.contentLength());
            }
            transfer.ensureActive();
            Apks.Part part = Apks.inspect(context, file);
            if (!part.packageName().equals(context.getPackageName())) {
                throw new IOException(UiText.get(R.string.copy_update_package_name_does_not_match_curren_395, "更新包名与当前应用不一致：") + part.packageName());
            }
            PackageInfo installed = Apks.installed(context, context.getPackageName(),
                    android.os.Build.VERSION.SDK_INT >= 28
                            ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                            : android.content.pm.PackageManager.GET_SIGNATURES);
            if (installed != null) {
                if (part.versionCode() < Apks.code(installed)) {
                    throw new IOException(UiText.get(R.string.copy_downloaded_version_is_lower_than_installe_138, "下载版本低于当前已安装版本，已拒绝降级"));
                }
                if (part.versionCode() == Apks.code(installed)) {
                    throw new IOException(context.getString(R.string.source_version_current));
                }
                List<String> pins = Apks.installedSigners(installed);
                boolean certMatches = Signatures.matches(pins, part.certificates())
                        || (android.os.Build.VERSION.SDK_INT >= 28 && pins.size() == 1 && part.certificates().size() == 1
                        && part.previousSigners().contains(pins.get(0)));
                if (!certMatches) {
                    throw new SignatureConflictException(UiText.get(R.string.copy_the_new_version_s_signing_certificate_doe_373, "新版本签名证书与当前已安装的 SourceStore 不一致，系统不允许直接覆盖安装。请前往发布页手动处理或卸载后安装。"));
                }
            }
            return new Apks.Prepared(stage, List.of(part), "", release.version());
        } catch (Exception error) {
            Apks.discard(stage);
            throw error;
        }
    }

    private static boolean allowedDownloadHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("github.com")
                || h.equals("objects.githubusercontent.com")
                || h.equals("release-assets.githubusercontent.com")
                || h.endsWith(".githubusercontent.com");
    }

    static int compare(String first, String second) {
        List<Integer> left = parts(first);
        List<Integer> right = parts(second);
        for (int index = 0; index < left.size(); index++) {
            int order = Integer.compare(left.get(index), right.get(index));
            if (order != 0) return order;
        }
        return 0;
    }

    private static List<Integer> parts(String value) {
        var version = STABLE.matcher(value);
        if (!version.matches()) throw new IllegalArgumentException(UiText.get(R.string.copy_version_tag_must_use_vmajor_minor_patch_485, "版本标签须采用 v主版本.次版本.修订号"));
        return List.of(Integer.parseInt(version.group(1)), Integer.parseInt(version.group(2)), Integer.parseInt(version.group(3)));
    }
}
