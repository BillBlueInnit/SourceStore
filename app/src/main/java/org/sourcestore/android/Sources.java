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
    private static final Pattern GITHUB = Pattern.compile("https://github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)/?");
    private static final Pattern VIVO = Pattern.compile("https://detail-browser\\.vivo\\.com\\.cn/v115/index\\.html\\?appId=([1-9][0-9]*)");
    private static final Pattern VIVO_CDN = Pattern.compile("apkwificdn[0-9]+(?:-v6dl)?\\.vivo\\.com\\.cn");
    private static final String VIVO_WEBSITE = "https://www.vivo.com.cn/floating/downLoad";
    private static final String MOBILE = "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 Chrome/130.0.0.0 Mobile Safari/537.36";
    private static final Set<String> GITHUB_ASSETS = Set.of("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com");

    record Resolved(String url, Predicate<String> allowed, String label, long declaredVersion) {}
    record VivoMetadata(String versionName, long versionCode) {}

    static void validate(String type, String url, String id) {
        Network.https(url);
        boolean recognized = switch (type) {
            case "direct" -> true;
            case "github" -> {
                var repo = GITHUB.matcher(url);
                yield repo.matches() && !Set.of(".", "..").contains(repo.group(1))
                        && !Set.of(".", "..").contains(repo.group(2));
            }
            case "vivo" -> VIVO.matcher(url).matches();
            case "vivo-website" -> url.equals(VIVO_WEBSITE) && id.equals("com.vivo.space");
            default -> false;
        };
        if (!recognized) throw new IllegalArgumentException("不支持的来源地址或类型");
    }

    static String infer(String url) {
        if (GITHUB.matcher(url).matches()) return "github";
        if (VIVO.matcher(url).matches()) return "vivo";
        if (VIVO_WEBSITE.equals(url)) return "vivo-website";
        if (Network.https(url).encodedPath().toLowerCase(Locale.ROOT).endsWith(".apk")) return "direct";
        throw new IllegalArgumentException("仅支持 HTTPS APK、GitHub Releases 与已知 vivo 地址");
    }

    static Resolved resolve(Catalog.App app, Network.Transfer transfer) throws IOException {
        validate(app.sourceType(), app.sourceUrl(), app.packageName());
        return switch (app.sourceType()) {
            case "direct" -> {
                String host = Network.https(app.sourceUrl()).host();
                yield new Resolved(app.sourceUrl(), host::equals, "", 0);
            }
            case "github" -> github(app.sourceUrl(), transfer);
            case "vivo" -> vivo(app, transfer);
            case "vivo-website" -> vivoWebsite(transfer);
            default -> throw new IOException("来源暂不可用");
        };
    }

    private static JsonObject json(String url, Network.Transfer transfer, String agent) throws IOException {
        String host = Network.https(url).host();
        return Catalog.JSON.fromJson(new String(Network.bytes(url, host::equals, transfer, agent, Catalog.LIMIT),
                StandardCharsets.UTF_8), JsonObject.class);
    }

    private static Resolved github(String url, Network.Transfer transfer) throws IOException {
        var repo = GITHUB.matcher(url);
        if (!repo.matches()) throw new IOException("GitHub 仓库无效");
        String path = repo.group(1) + "/" + repo.group(2);
        JsonObject release = json("https://api.github.com/repos/" + path + "/releases/latest",
                transfer, "SourceStore/0.1");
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
        if (choices.size() != 1) throw new IOException("GitHub 发布中没有唯一或通用 APK");
        String download = Catalog.string(choices.get(0), "browser_download_url");
        var parsed = Network.https(download);
        if (!parsed.host().equals("github.com") || !parsed.encodedPath().toLowerCase(Locale.ROOT)
                .startsWith(("/" + path + "/releases/download/").toLowerCase(Locale.ROOT))) {
            throw new IOException("GitHub 下载地址与配置仓库不符");
        }
        return new Resolved(download, GITHUB_ASSETS::contains, Catalog.string(release, "tag_name"), 0);
    }

    static VivoMetadata vivoMetadata(Catalog.App app, Network.Transfer transfer) throws IOException {
        var data = vivoDetail(app.sourceUrl(), app.packageName(), transfer);
        long code = Long.parseLong(data.get("version_code").getAsString());
        if (code <= 0) throw new IOException("vivo 版本号无效");
        return new VivoMetadata(Catalog.string(data, "version_name"), code);
    }

    static String vivoIcon(String sourceUrl, String packageName, Network.Transfer transfer) throws IOException {
        return checkVivoIcon(Catalog.string(vivoDetail(sourceUrl, packageName, transfer), "icon_url"));
    }

    static String checkVivoIcon(String url) throws IOException {
        var icon = Network.https(url);
        if (!icon.host().equals("imgwsdl.vivo.com.cn") || !icon.encodedPath().startsWith("/appstore/")) {
            throw new IOException("vivo 图标来源不受支持");
        }
        return url;
    }

    private static JsonObject vivoDetail(String sourceUrl, String packageName, Network.Transfer transfer) throws IOException {
        var detail = VIVO.matcher(sourceUrl);
        if (!detail.matches()) throw new IOException("vivo 应用地址无效");
        String id = detail.group(1);
        var data = json("https://h5-api.appstore.vivo.com.cn/detailInfo?appId=" + id, transfer, "SourceStore/0.1");
        if (data == null || !data.has("id") || !data.get("id").isJsonPrimitive()
                || !id.equals(data.get("id").getAsString()) || !packageName.equals(Catalog.string(data, "package_name"))) {
            throw new IOException("vivo 元数据返回了其他应用");
        }
        return data;
    }

    private static Resolved vivo(Catalog.App app, Network.Transfer transfer) throws IOException {
        VivoMetadata data = vivoMetadata(app, transfer);
        var detail = VIVO.matcher(app.sourceUrl());
        if (!detail.matches()) throw new IOException("vivo 应用地址无效");
        String id = detail.group(1);
        String location = Network.redirect("https://appstore.vivo.com.cn/appinfo/downloadApkFile?id=" + id, transfer);
        var uri = okhttp3.HttpUrl.parse(location);
        if (uri == null || !VIVO_CDN.matcher(uri.host()).matches() || !uri.username().isEmpty()
                || !uri.password().isEmpty() || uri.fragment() != null
                || uri.port() != (uri.isHttps() ? 443 : 80)
                || !uri.encodedPath().startsWith("/appstore/") || !uri.encodedPath().endsWith(".apk")) {
            throw new IOException("vivo 返回了无法识别的 APK 下载位置");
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
            throw new IOException("vivo 官网分发渠道暂不可用");
        }
        return new Resolved(url, "cn-exstatic-vivofs.iqoo.com"::equals, "", 0);
    }
}
