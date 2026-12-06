package org.sourcestore.android;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

final class Sources {
    static final String ARKNIGHTS_PACKAGE = "com.hypergryph.arknights";
    static final String ARKNIGHTS_DOWNLOAD = "https://ak.hypergryph.com/downloads/android_lastest";
    private static final Set<String> ARKNIGHTS_HOSTS = Set.of("ak.hypergryph.com", "launcher.hypergryph.com", "ak.hycdn.cn");
    private static final String USER_AGENT = "SourceStore/0.4.0";
    private static final Pattern GITHUB = Pattern.compile("https://github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)/?");
    private static final Pattern TENCENT = Pattern.compile("https://sj\\.qq\\.com/appdetail/([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+)/?");
    private static final String TENCENT_API = "https://upage.html5.qq.com/wechat-apkinfo";
    private static final Pattern TENCENT_ENTRY = Pattern.compile("[a-z0-9-]+\\.dd\\.qq\\.com");
    private static final Pattern VIVO = Pattern.compile("https://detail-browser\\.vivo\\.com\\.cn/v115/index\\.html\\?appId=([1-9][0-9]*)");
    private static final Pattern VIVO_CDN = Pattern.compile("apkwificdn[0-9]+(?:-v6dl)?\\.vivo\\.com\\.cn");
    private static final String VIVO_WEBSITE = "https://www.vivo.com.cn/floating/downLoad";
    private static final String MOBILE = "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 Chrome/130.0.0.0 Mobile Safari/537.36";
    private static final Set<String> GITHUB_ASSETS = Set.of("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com");

    record Resolved(String url, Predicate<String> allowed, String label, long declaredVersion) {}
    record StoreMetadata(String versionName, long versionCode) {}
    record AppPreview(String description, java.util.List<String> thumbs, java.util.List<String> fullImages) {}

    static void validate(String type, String url, String id) {
        Network.https(url);
        boolean recognized = switch (type) {
            case "direct" -> true;
            case "github" -> {
                var repo = GITHUB.matcher(url);
                yield repo.matches() && !Set.of(".", "..").contains(repo.group(1))
                        && !Set.of(".", "..").contains(repo.group(2));
            }
            case "tencent" -> {
                var detail = TENCENT.matcher(url);
                yield detail.matches() && detail.group(1).equals(id);
            }
            case "vivo" -> VIVO.matcher(url).matches();
            case "vivo-website" -> url.equals(VIVO_WEBSITE) && id.equals("com.vivo.space");
            default -> false;
        };
        if (!recognized) throw new IllegalArgumentException(UiText.get(R.string.copy_unsupported_source_url_or_type_146, "不支持的来源地址或类型"));
    }

    static String infer(String url) {
        if (GITHUB.matcher(url).matches()) return "github";
        if (TENCENT.matcher(url).matches()) return "tencent";
        if (VIVO.matcher(url).matches()) return "vivo";
        if (VIVO_WEBSITE.equals(url)) return "vivo-website";
        if (ARKNIGHTS_DOWNLOAD.equals(url) || Network.https(url).encodedPath().toLowerCase(Locale.ROOT).endsWith(".apk")) return "direct";
        throw new IllegalArgumentException(UiText.get(R.string.copy_only_supports_https_apk_github_releases_t_151, "仅支持 HTTPS APK、GitHub Releases、应用宝与已知 vivo 地址"));
    }

    static Resolved resolve(Catalog.App app, Network.Transfer transfer) throws IOException {
        validate(app.sourceType(), app.sourceUrl(), app.packageName());
        return switch (app.sourceType()) {
            case "direct" -> {
                if (officialGame(app)) yield new Resolved(app.sourceUrl(), ARKNIGHTS_HOSTS::contains, "", 0);
                String host = Network.https(app.sourceUrl()).host();
                yield new Resolved(app.sourceUrl(), host::equals, "", 0);
            }
            case "github" -> github(app.sourceUrl(), transfer);
            case "tencent" -> tencent(app, transfer);
            case "vivo" -> vivo(app, transfer);
            case "vivo-website" -> vivoWebsite(transfer);
            default -> throw new IOException(UiText.get(R.string.copy_source_temporarily_unavailable_424, "来源暂不可用"));
        };
    }

    static boolean officialGame(Catalog.App app) {
        return app != null && app.trusted() && "direct".equals(app.sourceType())
                && ARKNIGHTS_PACKAGE.equals(app.packageName()) && ARKNIGHTS_DOWNLOAD.equals(app.sourceUrl());
    }

    private static JsonObject json(String url, Network.Transfer transfer, String agent) throws IOException {
        String host = Network.https(url).host();
        return Catalog.JSON.fromJson(new String(Network.bytes(url, host::equals, transfer, agent, Catalog.LIMIT),
                StandardCharsets.UTF_8), JsonObject.class);
    }

    private static Resolved github(String url, Network.Transfer transfer) throws IOException {
        var repo = GITHUB.matcher(url);
        if (!repo.matches()) throw new IOException(UiText.get(R.string.copy_invalid_github_repository_62, "GitHub 仓库无效"));
        String path = repo.group(1) + "/" + repo.group(2);
        JsonObject release = json("https://api.github.com/repos/" + path + "/releases/latest",
                transfer, USER_AGENT);
        var all = new ArrayList<JsonObject>();
        var universal = new ArrayList<JsonObject>();
        for (JsonElement asset : Catalog.array(release, "assets")) {
            var item = asset.getAsJsonObject();
            String name = Catalog.string(item, "name").toLowerCase(Locale.ROOT);
            if (name.endsWith(".apk")) {
                all.add(item);
                if (name.contains("universal") || name.contains("noarch")) universal.add(item);
            }
        }
        var choices = universal.isEmpty() ? all : universal;
        if (choices.size() != 1) throw new IOException(UiText.get(R.string.copy_no_unique_or_universal_apk_in_github_rele_63, "GitHub 发布中没有唯一或通用 APK"));
        String download = Catalog.string(choices.get(0), "browser_download_url");
        var parsed = Network.https(download);
        if (!parsed.host().equals("github.com") || !parsed.encodedPath().toLowerCase(Locale.ROOT)
                .startsWith(("/" + path + "/releases/download/").toLowerCase(Locale.ROOT))) {
            throw new IOException(UiText.get(R.string.copy_github_download_url_does_not_match_config_61, "GitHub 下载地址与配置仓库不符"));
        }
        return new Resolved(download, GITHUB_ASSETS::contains, Catalog.string(release, "tag_name"), 0);
    }

    static StoreMetadata tencentMetadata(Catalog.App app, Network.Transfer transfer) throws IOException {
        var data = tencentDetail(app.sourceUrl(), app.packageName(), transfer);
        long code = parseVersionCode(data, "version_code", UiText.get(R.string.copy_invalid_tencent_app_store_version_309, "应用宝版本号无效"));
        return new StoreMetadata(Catalog.string(data, "version_name"), code);
    }

    static String tencentIcon(String sourceUrl, String packageName, Network.Transfer transfer) throws IOException {
        var data = tencentDetail(sourceUrl, packageName, transfer);
        for (String key : new String[]{"logo256", "logo_big", "logo128", "logo_mid"}) {
            var item = data.get(key);
            if (item != null && item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
                String value = item.getAsString().trim();
                if (!value.isEmpty()) return checkTencentIcon(upgradeHttps(value));
            }
        }
        throw new IOException(UiText.get(R.string.copy_tencent_app_store_did_not_return_a_usable_307, "应用宝未返回可用图标地址"));
    }

    static String checkTencentIcon(String url) throws IOException {
        var icon = Network.https(url);
        String host = icon.host().toLowerCase(Locale.ROOT);
        if ((!host.equals("pp.myapp.com") && !host.endsWith(".myapp.com"))
                || !icon.encodedPath().startsWith("/ma_icon/")) {
            throw new IOException(UiText.get(R.string.copy_unsupported_tencent_app_store_icon_source_303, "应用宝图标来源不受支持"));
        }
        return url;
    }

    static boolean tencentCdn(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.endsWith(".dd.qq.com") || lower.endsWith(".tcdnos.com") || lower.endsWith(".tfogc.com")
                || lower.endsWith(".myapp.com") || lower.endsWith(".myqcloud.com")
                || lower.endsWith(".qcloudcdn.com") || lower.endsWith(".qq.com");
    }

    private static String upgradeHttps(String value) throws IOException {
        var parsed = okhttp3.HttpUrl.parse(value);
        if (parsed == null || !parsed.username().isEmpty() || !parsed.password().isEmpty()
                || parsed.fragment() != null || parsed.port() != (parsed.isHttps() ? 443 : 80)) {
            throw new IOException(UiText.get(R.string.copy_invalid_source_url_format_423, "来源地址格式无效"));
        }
        return parsed.newBuilder().scheme("https").port(443).build().toString();
    }

    private static JsonObject tencentRecord(String sourceUrl, String packageName, Network.Transfer transfer) throws IOException {
        var detail = TENCENT.matcher(sourceUrl);
        if (!detail.matches() || !detail.group(1).equals(packageName)) throw new IOException(UiText.get(R.string.copy_invalid_tencent_app_store_app_url_304, "应用宝应用地址无效"));
        var payload = new JsonObject();
        payload.addProperty("packagename", packageName);
        byte[] raw = Network.postJson(TENCENT_API, Catalog.JSON.toJson(payload),
                "upage.html5.qq.com"::equals, transfer, USER_AGENT, Catalog.LIMIT);
        var root = Catalog.JSON.fromJson(new String(raw, StandardCharsets.UTF_8), JsonObject.class);
        if (root == null || !root.has("ret") || root.get("ret").getAsInt() != 0
                || !root.has("app_detail_records") || !root.get("app_detail_records").isJsonObject()) {
            throw new IOException(UiText.get(R.string.copy_tencent_app_store_did_not_return_valid_ap_308, "应用宝未返回有效应用信息"));
        }
        var records = root.getAsJsonObject("app_detail_records");
        if (!records.has(packageName) || !records.get(packageName).isJsonObject()) {
            throw new IOException(UiText.get(R.string.copy_app_not_listed_on_tencent_app_store_306, "应用宝未收录该应用"));
        }
        return records.getAsJsonObject(packageName);
    }

    private static JsonObject tencentDetail(String sourceUrl, String packageName, Network.Transfer transfer) throws IOException {
        var record = tencentRecord(sourceUrl, packageName, transfer);
        if (!record.has("apk_all_data") || !record.get("apk_all_data").isJsonObject()) {
            throw new IOException(UiText.get(R.string.copy_tencent_app_store_did_not_provide_package_305, "应用宝未提供该应用的安装包元数据"));
        }
        var apk = record.getAsJsonObject("apk_all_data");
        if (!packageName.equals(Catalog.string(apk, "package_name"))) {
            throw new IOException(UiText.get(R.string.copy_tencent_app_store_metadata_returned_a_dif_301, "应用宝元数据返回了其他应用"));
        }
        return apk;
    }

    static AppPreview preview(Catalog.App app, Network.Transfer transfer) throws IOException {
        if ("tencent".equals(app.sourceType())) {
            var record = tencentRecord(app.sourceUrl(), app.packageName(), transfer);
            var apk = record.has("apk_all_data") && record.get("apk_all_data").isJsonObject()
                    ? record.getAsJsonObject("apk_all_data") : new JsonObject();
            var info = record.has("app_info") && record.get("app_info").isJsonObject()
                    ? record.getAsJsonObject("app_info") : new JsonObject();
            String desc = optionalString(info, "desc");
            if (desc.isEmpty()) desc = optionalString(info, "editor_intro");
            var thumbs = collectTencentImages(apk, "snapshot_mids");
            var fulls = collectTencentImages(apk, "snapshot_bigs");
            if (thumbs.isEmpty()) thumbs = collectTencentImages(apk, "snapshot480s");
            if (thumbs.isEmpty()) thumbs = fulls;
            if (fulls.isEmpty()) fulls = thumbs;
            return new AppPreview(desc, java.util.List.copyOf(thumbs), java.util.List.copyOf(fulls));
        }
        if ("vivo".equals(app.sourceType())) {
            var data = vivoDetail(app.sourceUrl(), app.packageName(), transfer);
            String rawDesc = optionalString(data, "introduction")
                    .replaceAll("(?i)<br\\s*/?>", "\n")
                    .replaceAll("<[^>]+>", "").trim();
            var shots = new ArrayList<String>();
            if (data.has("screenshotList") && data.get("screenshotList").isJsonArray()) {
                for (JsonElement el : data.getAsJsonArray("screenshotList")) {
                    if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) continue;
                    String u = el.getAsString().trim();
                    try {
                        var parsed = Network.https(u);
                        if (parsed.host().equals("imgwsdl.vivo.com.cn") && parsed.encodedPath().startsWith("/appstore/")) {
                            shots.add(u);
                        }
                    } catch (IllegalArgumentException ignored) {}
                    if (shots.size() >= 8) break;
                }
            }
            return new AppPreview(rawDesc, java.util.List.copyOf(shots), java.util.List.copyOf(shots));
        }
        return new AppPreview("", java.util.List.of(), java.util.List.of());
    }

    private static String optionalString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonPrimitive()) return "";
        return obj.get(key).getAsString().trim();
    }

    private static ArrayList<String> collectTencentImages(JsonObject apk, String key) {
        var result = new ArrayList<String>();
        if (!apk.has(key) || !apk.get(key).isJsonArray()) return result;
        for (JsonElement el : apk.getAsJsonArray(key)) {
            if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) continue;
            try {
                String u = upgradeHttps(el.getAsString().trim());
                var parsed = Network.https(u);
                String host = parsed.host().toLowerCase(Locale.ROOT);
                if (host.equals("pp.myapp.com") || host.endsWith(".myapp.com")) result.add(u);
            } catch (IOException | IllegalArgumentException ignored) {}
            if (result.size() >= 8) break;
        }
        return result;
    }

    private static Resolved tencent(Catalog.App app, Network.Transfer transfer) throws IOException {
        var data = tencentDetail(app.sourceUrl(), app.packageName(), transfer);
        long code = parseVersionCode(data, "version_code", UiText.get(R.string.copy_invalid_tencent_app_store_version_309, "应用宝版本号无效"));
        String versionName = Catalog.string(data, "version_name");
        String rawUrl = Catalog.string(data, "url");
        String httpsUrl = upgradeHttps(rawUrl);
        var uri = Network.https(httpsUrl);
        if (!TENCENT_ENTRY.matcher(uri.host().toLowerCase(Locale.ROOT)).matches()
                || !uri.encodedPath().toLowerCase(Locale.ROOT).endsWith(".apk")) {
            throw new IOException(UiText.get(R.string.copy_tencent_app_store_returned_an_unrecognize_310, "应用宝返回了无法识别的 APK 下载位置"));
        }
        return new Resolved(httpsUrl, Sources::tencentCdn, versionName, code);
    }

    static StoreMetadata vivoMetadata(Catalog.App app, Network.Transfer transfer) throws IOException {
        var data = vivoDetail(app.sourceUrl(), app.packageName(), transfer);
        long code = parseVersionCode(data, "version_code", UiText.get(R.string.copy_invalid_vivo_version_number_129, "vivo 版本号无效"));
        return new StoreMetadata(Catalog.string(data, "version_name"), code);
    }

    private static long parseVersionCode(JsonObject data, String key, String error) throws IOException {
        if (data == null || !data.has(key) || !data.get(key).isJsonPrimitive()) throw new IOException(error);
        try {
            long code = Long.parseLong(data.get(key).getAsString().trim());
            if (code <= 0) throw new IOException(error);
            return code;
        } catch (NumberFormatException ignored) {
            throw new IOException(error);
        }
    }

    static String vivoIcon(String sourceUrl, String packageName, Network.Transfer transfer) throws IOException {
        return checkVivoIcon(Catalog.string(vivoDetail(sourceUrl, packageName, transfer), "icon_url"));
    }

    static String checkVivoIcon(String url) throws IOException {
        var icon = Network.https(url);
        if (!icon.host().equals("imgwsdl.vivo.com.cn") || !icon.encodedPath().startsWith("/appstore/")) {
            throw new IOException(UiText.get(R.string.copy_unsupported_vivo_icon_source_123, "vivo 图标来源不受支持"));
        }
        return url;
    }

    private static JsonObject vivoDetail(String sourceUrl, String packageName, Network.Transfer transfer) throws IOException {
        var detail = VIVO.matcher(sourceUrl);
        if (!detail.matches()) throw new IOException(UiText.get(R.string.copy_invalid_vivo_app_url_128, "vivo 应用地址无效"));
        String id = detail.group(1);
        var data = json("https://h5-api.appstore.vivo.com.cn/detailInfo?appId=" + id, transfer, USER_AGENT);
        if (data == null || !data.has("id") || !data.get("id").isJsonPrimitive()
                || !id.equals(data.get("id").getAsString()) || !packageName.equals(Catalog.string(data, "package_name"))) {
            throw new IOException(UiText.get(R.string.copy_vivo_metadata_returned_a_different_app_122, "vivo 元数据返回了其他应用"));
        }
        return data;
    }

    private static Resolved vivo(Catalog.App app, Network.Transfer transfer) throws IOException {
        StoreMetadata data = vivoMetadata(app, transfer);
        var detail = VIVO.matcher(app.sourceUrl());
        if (!detail.matches()) throw new IOException(UiText.get(R.string.copy_invalid_vivo_app_url_128, "vivo 应用地址无效"));
        String id = detail.group(1);
        String location = Network.redirect("https://appstore.vivo.com.cn/appinfo/downloadApkFile?id=" + id, transfer);
        var uri = okhttp3.HttpUrl.parse(location);
        if (uri == null || !VIVO_CDN.matcher(uri.host()).matches() || !uri.username().isEmpty()
                || !uri.password().isEmpty() || uri.fragment() != null
                || uri.port() != (uri.isHttps() ? 443 : 80)
                || !uri.encodedPath().startsWith("/appstore/") || !uri.encodedPath().endsWith(".apk")) {
            throw new IOException(UiText.get(R.string.copy_vivo_returned_an_unrecognized_apk_downloa_130, "vivo 返回了无法识别的 APK 下载位置"));
        }
        return new Resolved(uri.newBuilder().scheme("https").port(443).build().toString(),
                hostname -> VIVO_CDN.matcher(hostname).matches(), data.versionName(), data.versionCode());
    }

    private static Resolved vivoWebsite(Network.Transfer transfer) throws IOException {
        var data = json(VIVO_WEBSITE, transfer, MOBILE);
        var detail = data.getAsJsonObject("data");
        String url = Catalog.string(detail, "downLoadUrl");
        if (data.get("code").getAsInt() != 0 || !detail.get("affirmVivo").getAsJsonPrimitive().isBoolean()
                || detail.get("affirmVivo").getAsBoolean()
                || !url.matches("https://cn-exstatic-vivofs\\.iqoo\\.com/[A-Za-z0-9_/-]+\\.apk")) {
            throw new IOException(UiText.get(R.string.copy_vivo_official_website_distribution_channe_125, "vivo 官网分发渠道暂不可用"));
        }
        return new Resolved(url, "cn-exstatic-vivofs.iqoo.com"::equals, "", 0);
    }
}
