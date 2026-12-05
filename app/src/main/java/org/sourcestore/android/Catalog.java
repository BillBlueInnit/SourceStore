package org.sourcestore.android;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class Catalog {
    static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).disableHtmlEscaping().create();
    static final Set<String> TYPES = Set.of("direct", "github", "tencent", "vivo", "vivo-website");
    static final int LIMIT = 8_000_000;

    record Artifact(long versionCode, String sha256, long sizeBytes) {}
    record Icon(String url, String license, String attribution) {}
    record App(String packageName, String name, String category, String publisher, String sourceType,
               String sourceUrl, String versionName, long versionCode, List<String> certificates,
               String verifiedAt, String validUntil, Artifact artifact, Icon icon) {
        boolean trusted() { return !certificates.isEmpty(); }
    }
    record Feed(String sourceId, Instant generatedAt, List<App> apps) {}

    static Feed parse(String json) {
        if (json.length() > LIMIT) throw new IllegalArgumentException(UiText.get(R.string.copy_catalog_too_large_496, "目录过大"));
        var object = JSON.fromJson(json, JsonObject.class);
        if (number(object, "schemaVersion") != 1) throw new IllegalArgumentException(UiText.get(R.string.copy_unsupported_catalog_version_147, "不支持的目录版本"));
        String source = string(object, "sourceId");
        if (!source.matches("[a-z0-9][a-z0-9-]{0,63}")) throw new IllegalArgumentException(UiText.get(R.string.copy_invalid_source_id_416, "来源 ID 无效"));
        Instant generated = Instant.parse(string(object, "generatedAt"));
        var apps = array(object, "apps");
        if (apps.size() > 3_000) throw new IllegalArgumentException(UiText.get(R.string.copy_too_many_catalog_entries_494, "目录条目过多"));
        List<App> result = new ArrayList<>();
        Set<String> packages = new HashSet<>();
        for (JsonElement element : apps) {
            JsonObject app = element.getAsJsonObject();
            String id = string(app, "packageName");
            if (!packageName(id) || !packages.add(id)) throw new IllegalArgumentException(UiText.get(R.string.copy_invalid_or_duplicate_package_name_375, "无效或重复包名"));
            String kind = string(app, "sourceType");
            String url = string(app, "sourceUrl");
            Sources.validate(kind, url, id);
            long version = number(app, "versionCode");
            var pins = new ArrayList<String>();
            for (var fp : array(app, "certificates")) {
                if (!fp.isJsonPrimitive() || !fp.getAsJsonPrimitive().isString()) {
                    throw new IllegalArgumentException(UiText.get(R.string.copy_invalid_certificate_format_564, "证书格式无效"));
                }
                pins.add(fp.getAsString());
            }
            var certificates = Signatures.normalize(pins);
            String time = string(app, "verifiedAt");
            Instant verified = Instant.parse(time);
            if (verified.isAfter(generated)) throw new IllegalArgumentException(UiText.get(R.string.copy_catalog_verification_time_is_later_than_g_497, "目录验证时间晚于生成时间"));
            String expires = app.has("validUntil") ? string(app, "validUntil") : "";
            if (!expires.isEmpty() && !Instant.parse(expires).isAfter(verified)) {
                throw new IllegalArgumentException(UiText.get(R.string.copy_invalid_verification_validity_period_609, "验证有效期无效"));
            }
            Artifact artifact = null;
            if (app.has("artifact")) {
                var item = app.getAsJsonObject("artifact");
                long bound = number(item, "versionCode");
                if (bound != version) throw new IllegalArgumentException(UiText.get(R.string.copy_artifact_digest_version_does_not_match_ca_181, "制品摘要版本与目录不符"));
                artifact = new Artifact(bound, Signatures.fingerprint(string(item, "sha256")),
                        number(item, "sizeBytes"));
            }
            Icon icon = null;
            if (app.has("icon")) {
                var item = app.getAsJsonObject("icon");
                String iconUrl = string(item, "url");
                Network.https(iconUrl);
                icon = new Icon(iconUrl, string(item, "license"), string(item, "attribution"));
            }
            result.add(new App(id, string(app, "name"), string(app, "category"), string(app, "publisher"),
                    kind, url, string(app, "versionName"), version, certificates, time, expires, artifact, icon));
        }
        return new Feed(source, generated, List.copyOf(result));
    }

    static boolean packageName(String value) {
        return value != null && value.length() <= 255 && value.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    }

    static String string(JsonObject obj, String key) {
        var item = obj == null ? null : obj.get(key);
        if (item == null || !item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(UiText.get(R.string.copy_missing_text_field_541, "缺少文本字段 ") + key);
        }
        String value = item.getAsString().trim();
        if (value.isEmpty() || value.length() > 2_048 || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(UiText.get(R.string.copy_invalid_text_field_378, "无效文本字段 ") + key);
        }
        return value;
    }

    static long number(JsonObject obj, String key) {
        var item = obj == null ? null : obj.get(key);
        if (item == null || !item.isJsonPrimitive() || !item.getAsJsonPrimitive().isNumber()
                || !item.getAsString().matches("[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException(UiText.get(R.string.copy_invalid_numeric_field_376, "无效数字字段 ") + key);
        }
        return Long.parseLong(item.getAsString());
    }

    static JsonArray array(JsonObject obj, String key) {
        var item = obj == null ? null : obj.get(key);
        if (item == null || !item.isJsonArray()) throw new IllegalArgumentException(UiText.get(R.string.copy_invalid_array_field_377, "无效数组字段 ") + key);
        return item.getAsJsonArray();
    }
}
