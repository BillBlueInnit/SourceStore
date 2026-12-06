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
        if (input == null || input.length() > Catalog.LIMIT) throw new IllegalArgumentException(UiText.get(R.string.copy_import_file_is_too_large_or_empty_260, "导入文件过大或为空"));
        JsonElement root = Catalog.JSON.fromJson(input, JsonElement.class);
        JsonArray list = entries(root, 0);
        if (list.size() > 3_000) throw new IllegalArgumentException(UiText.get(R.string.copy_import_entries_exceed_3000_261, "导入条目超过 3000"));
        var entries = new ArrayList<Entry>();
        var warnings = new ArrayList<String>();
        var seen = new java.util.HashMap<>(occupied);
        for (int index = 0; index < list.size(); index++) {
            String id = UiText.get(R.string.copy_no_511, "第 ") + (index + 1) + UiText.get(R.string.copy_items_28, " 项");
            try {
                JsonElement element = unpack(list.get(index));
                if (!element.isJsonObject()) throw new IllegalArgumentException(UiText.get(R.string.copy_entry_must_be_an_object_415, "条目必须为对象"));
                JsonObject item = element.getAsJsonObject();
                id = Catalog.string(item, "id");
                if (!Catalog.packageName(id)) throw new IllegalArgumentException(UiText.get(R.string.copy_missing_valid_android_package_name_542, "缺少有效 Android 包名"));
                String url = Catalog.string(item, "url");
                String type = Sources.infer(url);
                Sources.validate(type, url, id);

                JsonObject config = new JsonObject();
                if (item.has("additionalSettings") && !item.get("additionalSettings").isJsonNull()) {
                    JsonElement value = unpack(item.get("additionalSettings"));
                    if (!value.isJsonObject()) throw new IllegalArgumentException(UiText.get(R.string.copy_additionalsettings_must_be_a_json_object_117, "additionalSettings 必须是 JSON 对象"));
                    config = value.getAsJsonObject();
                }
                if (flag(item, "disabled") || flag(config, "disabled")) {
                    throw new IllegalArgumentException(UiText.get(R.string.copy_disabled_in_export_263, "导出中已停用"));
                }
                boolean trackOnly = flag(config, "trackOnly") || flag(item, "trackOnly");
                if (flag(config, "includePrereleases") || flag(config, "allowInsecure")) {
                    throw new IllegalArgumentException(UiText.get(R.string.copy_requires_a_pre_release_or_non_https_sourc_599, "需要客户端未支持的预发布或非 HTTPS 来源策略"));
                }
                var pins = new ArrayList<String>();
                if (item.has("certificates")) {
                    for (var pin : Catalog.array(item, "certificates")) {
                        if (!pin.isJsonPrimitive() || !pin.getAsJsonPrimitive().isString()) {
                            throw new IllegalArgumentException(UiText.get(R.string.copy_certificate_fingerprint_must_be_a_string_563, "证书指纹应为字符串"));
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
                        throw new IllegalArgumentException(UiText.get(R.string.copy_certificate_conflict_for_the_same_package_208, "同包名证书冲突，保留当前来源"));
                    }
                    if (!existing.sourceUrl().equals(url)) throw new IllegalArgumentException(UiText.get(R.string.copy_source_conflict_for_the_same_package_name_207, "同包名来源冲突，保留当前来源"));
                    throw new IllegalArgumentException(UiText.get(R.string.copy_same_package_name_and_source_already_exis_278, "已存在同包名与来源，保留现有信任设置"));
                }
                var app = new Catalog.App(id, optional(item, "name", id), category(item),
                        optional(item, "author", UiText.get(R.string.copy_publisher_pending_verification_196, "发布者待核对")), type, url, "", 0, List.copyOf(pins), "", "", null, null);
                seen.put(id, app);
                entries.add(new Entry(app, trackOnly));
                if (trackOnly) warnings.add(id + UiText.get(R.string.copy_track_only_1, " · 仅跟踪"));
                else if (!app.trusted()) warnings.add(id + UiText.get(R.string.copy_export_missing_channel_fingerprint_verify_5, " · 导出缺少渠道指纹，安装前需手动核对并填写"));
                var ignored = new TreeSet<>(config.keySet());
                ignored.removeAll(List.of("trackOnly", "disabled", "includePrereleases", "allowInsecure",
                        "allowedSigningCertHashes", "refreshBeforeDownload"));
                JsonObject declared = config;
                ignored.removeIf(key -> !meaningful(declared.get(key)));
                if (!ignored.isEmpty()) warnings.add(id + UiText.get(R.string.copy_settings_not_applied_10, " · 未应用设置 ") + String.join("、", ignored));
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
        if (value == null || depth > 3) throw new IllegalArgumentException(UiText.get(R.string.copy_unrecognized_obtainium_export_structure_405, "未识别 Obtainium 导出结构"));
        if (value.isJsonArray()) return value.getAsJsonArray();
        if (value.isJsonObject()) {
            var wrapper = value.getAsJsonObject();
            if (wrapper.has("schemaVersion") && Catalog.number(wrapper, "schemaVersion") > 2) {
                throw new IllegalArgumentException(UiText.get(R.string.copy_unsupported_obtainium_export_version_71, "Obtainium 导出版本超出支持范围"));
            }
            for (String key : List.of("apps", "data", "obtainium", "appData")) {
                if (wrapper.has(key)) return entries(wrapper.get(key), depth + 1);
            }
        }
        throw new IllegalArgumentException(UiText.get(R.string.copy_unrecognized_obtainium_export_structure_405, "未识别 Obtainium 导出结构"));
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
            throw new IllegalArgumentException(key + UiText.get(R.string.copy_must_be_a_boolean_21, " 必须为布尔值"));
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
            Map.entry(UiText.get(R.string.copy_social_messaging_503, "社交通讯"), "social"), Map.entry(UiText.get(R.string.copy_shopping_payments_582, "购物与支付"), "shopping"),
            Map.entry(UiText.get(R.string.copy_video_548, "视频"), "video"), Map.entry(UiText.get(R.string.copy_music_603, "音乐"), "music"),
            Map.entry(UiText.get(R.string.copy_maps_navigation_222, "地图与出行"), "travel"), Map.entry(UiText.get(R.string.copy_browsers_tools_475, "浏览器与工具"), "tools"),
            Map.entry(UiText.get(R.string.copy_news_reading_374, "新闻与阅读"), "news"), Map.entry(UiText.get(R.string.copy_system_smart_devices_522, "系统与智能设备"), "system"),
            Map.entry(UiText.get(R.string.copy_finance_banking_595, "金融银行"), "finance"), Map.entry(UiText.get(R.string.copy_office_productivity_186, "办公效率"), "productivity"),
            Map.entry(UiText.get(R.string.copy_lifestyle_487, "生活服务"), "lifestyle"), Map.entry(UiText.get(R.string.copy_education_226, "学习教育"), "education"),
            Map.entry(UiText.get(R.string.copy_health_medical_159, "健康医疗"), "health"), Map.entry(UiText.get(R.string.copy_photography_design_349, "拍摄与设计"), "photo"),
            Map.entry(UiText.get(R.string.copy_government_public_services_367, "政务民生"), "gov"), Map.entry(UiText.get(R.string.copy_games_community_482, "游戏与社区"), "games"));

    private static String category(JsonObject object) {
        JsonElement categories = object.get("categories");
        if (categories != null && categories.isJsonArray() && categories.getAsJsonArray().size() > 0) {
            var first = categories.getAsJsonArray().get(0);
            if (first.isJsonPrimitive() && first.getAsJsonPrimitive().isString()) {
                String category = first.getAsString().trim();
                if (!category.isEmpty() && category.length() <= 80 && category.chars().noneMatch(Character::isISOControl)) {
                    if ("游戏与社区".equals(category) || "Games & Community".equals(category)) return "games";
                    return CATEGORY_IDS.getOrDefault(category, category);
                }
            }
        }
        return UiText.get(R.string.copy_imported_283, "已导入");
    }
}
