package org.sourcestore.android;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

final class Obtainium {
    record Entry(Catalog.App app, boolean trackOnly) {}
    record Preview(List<Entry> entries, List<String> warnings) {}

    static Preview parse(String input, Map<String, Catalog.App> occupied) {
        if (input == null || input.length() > Catalog.LIMIT) throw new IllegalArgumentException("导入文件过大或为空");
        JsonElement root = Catalog.JSON.fromJson(input, JsonElement.class);
        JsonArray list = entries(root, 0);
        if (list.size() > 3_000) throw new IllegalArgumentException("导入条目超过 3000");
        var entries = new ArrayList<Entry>();
        var warnings = new ArrayList<String>();
        var seen = new java.util.HashMap<>(occupied);
        for (int index = 0; index < list.size(); index++) {
            String id = "第 " + (index + 1) + " 项";
            try {
                JsonElement element = unpack(list.get(index));
                if (!element.isJsonObject()) throw new IllegalArgumentException("条目必须为对象");
                JsonObject item = element.getAsJsonObject();
                id = Catalog.string(item, "id");
                if (!Catalog.packageName(id)) throw new IllegalArgumentException("缺少有效 Android 包名");
                String url = Catalog.string(item, "url");
                String type = Sources.infer(url);
                Sources.validate(type, url, id);

                JsonObject config = new JsonObject();
                if (item.has("additionalSettings") && !item.get("additionalSettings").isJsonNull()) {
                    JsonElement value = unpack(item.get("additionalSettings"));
                    if (!value.isJsonObject()) throw new IllegalArgumentException("additionalSettings 必须是 JSON 对象");
                    config = value.getAsJsonObject();
                }
                if (flag(item, "disabled") || flag(config, "disabled")) {
                    throw new IllegalArgumentException("导出中已停用");
                }
                boolean trackOnly = flag(config, "trackOnly") || flag(item, "trackOnly");
                if (flag(config, "includePrereleases") || flag(config, "allowInsecure")) {
                    throw new IllegalArgumentException("需要客户端未支持的预发布或非 HTTPS 来源策略");
                }
                var pins = new ArrayList<String>();
                if (item.has("certificates")) {
                    for (var pin : Catalog.array(item, "certificates")) {
                        if (!pin.isJsonPrimitive() || !pin.getAsJsonPrimitive().isString()) {
                            throw new IllegalArgumentException("证书指纹应为字符串");
                        }
                        pins.add(pin.getAsString());
                    }
                    pins = new ArrayList<>(Signatures.normalize(pins));
                } else if (config.has("allowedSigningCertHashes") && config.get("allowedSigningCertHashes").isJsonPrimitive()
                        && config.get("allowedSigningCertHashes").getAsJsonPrimitive().isString()) {
                    String rawHashes = config.get("allowedSigningCertHashes").getAsString().trim();
                    if (!rawHashes.isEmpty()) {
                        pins = new ArrayList<>(Signatures.normalize(List.of(rawHashes.split("[\\s,，;；]+"))));
                    }
                }
                Catalog.App existing = seen.get(id);
                if (existing != null) {
                    if (existing.trusted() && !pins.isEmpty() && !Signatures.matches(existing.certificates(), pins)) {
                        throw new IllegalArgumentException("同包名证书冲突，保留当前来源");
                    }
                    if (!existing.sourceUrl().equals(url)) throw new IllegalArgumentException("同包名来源冲突，保留当前来源");
                    throw new IllegalArgumentException("已存在同包名与来源，保留现有信任设置");
                }
                var app = new Catalog.App(id, optional(item, "name", id), category(item),
                        optional(item, "author", "发布者待核对"), type, url, "", 0, List.copyOf(pins), "", "", null, null);
                seen.put(id, app);
                entries.add(new Entry(app, trackOnly));
                if (trackOnly) warnings.add(id + " · 仅跟踪");
                else if (!app.trusted()) warnings.add(id + " · 导出缺少渠道指纹，安装前需手动核对并填写");
                var ignored = new TreeSet<>(config.keySet());
                ignored.removeAll(List.of("trackOnly", "disabled", "includePrereleases", "allowInsecure",
                        "allowedSigningCertHashes", "refreshBeforeDownload"));
                JsonObject declared = config;
                ignored.removeIf(key -> !meaningful(declared.get(key)));
                if (!ignored.isEmpty()) warnings.add(id + " · 未应用设置 " + String.join("、", ignored));
            } catch (RuntimeException error) {
                String reason = error.getLocalizedMessage();
                warnings.add(id + " · " + (reason == null ? error.getClass().getSimpleName() : reason));
            }
        }
        return new Preview(List.copyOf(entries), List.copyOf(warnings));
    }

    private static boolean meaningful(JsonElement item) {
        if (item == null || item.isJsonNull()) return false;
        if (item.isJsonPrimitive()) return !List.of("", "false", "0").contains(item.getAsString());
        return !(item.isJsonArray() && item.getAsJsonArray().size() == 0)
                && !(item.isJsonObject() && item.getAsJsonObject().size() == 0);
    }

    private static JsonArray entries(JsonElement raw, int depth) {
        var value = unpack(raw);
        if (value == null || depth > 3) throw new IllegalArgumentException("未识别 Obtainium 导出结构");
        if (value.isJsonArray()) return value.getAsJsonArray();
        if (value.isJsonObject()) {
            var wrapper = value.getAsJsonObject();
            if (wrapper.has("schemaVersion") && Catalog.number(wrapper, "schemaVersion") > 2) {
                throw new IllegalArgumentException("Obtainium 导出版本超出支持范围");
            }
            for (String key : List.of("apps", "data", "obtainium", "appData")) {
                if (wrapper.has(key)) return entries(wrapper.get(key), depth + 1);
            }
        }
        throw new IllegalArgumentException("未识别 Obtainium 导出结构");
    }

    private static JsonElement unpack(JsonElement value) {
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            return Catalog.JSON.fromJson(value.getAsString(), JsonElement.class);
        }
        return value;
    }

    private static boolean flag(JsonObject object, String key) {
        JsonElement item = object.get(key);
        if (item == null || item.isJsonNull()) return false;
        if (!item.isJsonPrimitive() || !List.of("true", "false").contains(item.getAsString())) {
            throw new IllegalArgumentException(key + " 必须为布尔值");
        }
        return item.getAsBoolean();
    }

    private static String optional(JsonObject object, String key, String fallback) {
        var value = object.get(key);
        if (value == null || value.isJsonNull() || value.isJsonPrimitive()
                && value.getAsJsonPrimitive().isString() && value.getAsString().trim().isEmpty()) return fallback;
        return Catalog.string(object, key);
    }

    private static final Map<String, String> CATEGORY_IDS = Map.ofEntries(
            Map.entry("社交通讯", "social"), Map.entry("购物与支付", "shopping"),
            Map.entry("视频", "video"), Map.entry("音乐", "music"),
            Map.entry("地图与出行", "travel"), Map.entry("浏览器与工具", "tools"),
            Map.entry("新闻与阅读", "news"), Map.entry("系统与智能设备", "system"),
            Map.entry("金融银行", "finance"), Map.entry("办公效率", "productivity"),
            Map.entry("生活服务", "lifestyle"), Map.entry("学习教育", "education"),
            Map.entry("健康医疗", "health"), Map.entry("拍摄与设计", "photo"),
            Map.entry("政务民生", "gov"), Map.entry("游戏与社区", "games"));

    private static String category(JsonObject object) {
        JsonElement categories = object.get("categories");
        if (categories != null && categories.isJsonArray() && categories.getAsJsonArray().size() > 0) {
            var first = categories.getAsJsonArray().get(0);
            if (first.isJsonPrimitive() && first.getAsJsonPrimitive().isString()) {
                String category = first.getAsString().trim();
                if (!category.isEmpty() && category.length() <= 80 && category.chars().noneMatch(Character::isISOControl)) {
                    return CATEGORY_IDS.getOrDefault(category, category);
                }
            }
        }
        return "已导入";
    }
}
