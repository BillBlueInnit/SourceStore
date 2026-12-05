package org.sourcestore.android;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

final class BundleToc {
    record Item(String path, String splitId, boolean base) {}
    record Selection(String packageName, List<Item> items) {}

    static Selection select(byte[] toc, SplitSelector.Device device) throws IOException {
        Message result = Message.read(toc);
        if (result.has(3) || result.has(5) || result.has(6) || result.has(9)) {
            throw new IOException(UiText.get(R.string.copy_apks_contains_asset_packs_test_mode_or_de_48, "APKS 含资产包、测试模式或设备组，暂不支持"));
        }
        Message best = null;
        long priority = -1;
        for (Message variant : result.messages(1)) {
            if (!matches(variant.message(1), device, true)) continue;
            long order = variant.integer(3);
            if (order > priority) {
                best = variant;
                priority = order;
            } else if (order == priority) {
                throw new IOException(UiText.get(R.string.copy_apks_contains_multiple_matching_variants_46, "APKS 包含同优先级的多个匹配变体"));
            }
        }
        if (best == null) throw new IOException(UiText.get(R.string.copy_no_apks_variant_matching_device_abi_sdk_a_473, "没有与设备 ABI、SDK 和屏幕匹配的 APKS 变体"));

        var modules = new LinkedHashMap<String, Message>();
        var dependencies = new HashSet<String>();
        for (Message set : best.messages(2)) {
            Message metadata = set.message(1);
            String module = metadata.string(1);
            long delivery = metadata.integer(6);
            if (delivery > 3 || metadata.integer(7) > 1 || metadata.has(8) || metadata.has(9)) {
                throw new IOException(UiText.get(R.string.copy_unsupported_apks_module_type_53, "APKS 模块类型超出支持范围"));
            }
            if (metadata.integer(3) != 0 || delivery >= 2 || metadata.integer(2) != 0) continue;
            if (metadata.has(5)) {
                var target = metadata.message(5);
                target.only(Set.of(1));
                if (!sdk(target.message(1), device)) continue;
            }
            if (module.isEmpty() || modules.putIfAbsent(module, set) != null) throw new IOException(UiText.get(R.string.copy_invalid_or_duplicate_apks_module_name_51, "APKS 模块名无效或重复"));
            dependencies.addAll(metadata.strings(4));
        }
        if (!modules.containsKey("base")) throw new IOException(UiText.get(R.string.copy_apks_is_missing_base_module_56, "APKS 缺少 base 模块"));
        if (!modules.keySet().containsAll(dependencies)) throw new IOException(UiText.get(R.string.copy_apks_is_missing_install_time_module_depen_58, "APKS 缺少安装时模块依赖"));

        var selection = new ArrayList<Item>();
        var paths = new HashSet<String>();
        boolean standalone = false;
        for (var module : modules.entrySet()) {
            int masters = 0;
            for (Message description : module.getValue().messages(2)) {
                if (!matches(description.message(1), device, false)) continue;
                String path = ZipGuard.path(description.string(2));
                if (!path.endsWith(".apk") || !paths.add(path)) throw new IOException(UiText.get(R.string.copy_invalid_or_duplicate_apks_artifact_path_45, "APKS 制品路径无效或重复"));
                if (description.has(3) == description.has(4)
                        || description.fields.stream().anyMatch(field -> field.id() >= 5 && field.id() <= 9)) {
                    throw new IOException(UiText.get(R.string.copy_unsupported_apks_artifact_type_43, "APKS 制品类型不受支持"));
                }
                if (description.has(4)) {
                    if (!module.getKey().equals("base") || !description.message(4).string(3).isEmpty()) {
                        throw new IOException(UiText.get(R.string.copy_invalid_apks_standalone_artifact_descript_55, "APKS 独立制品描述有误"));
                    }
                    standalone = true;
                    masters++;
                    selection.add(new Item(path, "", true));
                } else {
                    var split = description.message(3);
                    boolean master = split.integer(2) != 0;
                    if (master) masters++;
                    boolean base = master && module.getKey().equals("base");
                    String splitId = split.string(1);
                    if (base && splitId.equals("base")) splitId = "";
                    if (base != splitId.isEmpty()) throw new IOException(UiText.get(R.string.copy_apks_artifact_is_missing_an_explicit_spli_44, "APKS 制品缺少明确的 split ID"));
                    selection.add(new Item(path, splitId, base));
                }
            }
            if (masters != 1) throw new IOException(UiText.get(R.string.copy_apks_module_has_no_uniquely_matching_base_52, "APKS 模块没有唯一匹配的主包 ") + module.getKey());
        }
        if (standalone && selection.size() != 1) throw new IOException(UiText.get(R.string.copy_apks_mixes_standalone_and_split_apks_54, "APKS 混用独立 APK 和拆分 APK"));
        selection.sort((left, right) -> Boolean.compare(right.base(), left.base()));
        return new Selection(result.string(4), List.copyOf(selection));
    }

    private static boolean matches(Message target, SplitSelector.Device device, boolean variant) throws IOException {
        target.only(variant ? Set.of(1, 2, 3) : Set.of(1, 3, 4, 5));
        Message abi = target.message(variant ? 2 : 1);
        Message density = target.message(variant ? 3 : 4);
        Message sdk = target.message(variant ? 1 : 5);
        if (!pick(abi, value -> SplitSelector.preferredAbi(value, device), BundleToc::abi)) return false;
        if (!pick(density, value -> SplitSelector.preferredDensity(value, device.dpi()), BundleToc::dpi)) return false;
        if (!sdk(sdk, device)) return false;
        if (variant) return true;
        Message language = target.message(3);
        language.only(Set.of(1, 2));
        var values = language.strings(1);
        var alternative = language.strings(2);
        return values.isEmpty() ? alternative.isEmpty() || alternative.stream().noneMatch(device.languages()::contains)
                : values.stream().anyMatch(device.languages()::contains);
    }

    private static boolean sdk(Message target, SplitSelector.Device device) throws IOException {
        return pick(target, values -> values.stream().filter(value -> value <= device.sdk()).max(Integer::compareTo).orElse(null),
                value -> (int) value.message(1).integer(1));
    }

    private static String abi(Message message) throws IOException {
        long index = message.integer(1);
        if (index < 1 || index > SplitSelector.ABIS.size()) throw new IOException(UiText.get(R.string.copy_unknown_apks_abi_code_40, "APKS ABI 编号未知"));
        return SplitSelector.ABIS.get((int) index - 1);
    }

    private static Integer dpi(Message message) throws IOException {
        if (message.has(2)) {
            long dpi = message.integer(2);
            if (dpi < 1 || dpi > 10_000) throw new IOException(UiText.get(R.string.copy_invalid_apks_density_49, "APKS 密度无效"));
            return (int) dpi;
        }
        return switch ((int) message.integer(1)) {
            case 2 -> 120;
            case 3 -> 160;
            case 4 -> 213;
            case 5 -> 240;
            case 6 -> 320;
            case 7 -> 480;
            case 8 -> 640;
            default -> throw new IOException(UiText.get(R.string.copy_apks_screen_density_is_undefined_50, "APKS 屏幕密度未定义"));
        };
    }

    @FunctionalInterface private interface Decode<T> { T get(Message message) throws IOException; }

    private static <T> boolean pick(Message target, Function<Set<T>, T> best, Decode<T> decode) throws IOException {
        target.only(Set.of(1, 2));
        var values = new HashSet<T>();
        var alternatives = new HashSet<T>();
        for (Message part : target.messages(1)) values.add(decode.get(part));
        for (Message part : target.messages(2)) alternatives.add(decode.get(part));
        if (values.isEmpty() && alternatives.isEmpty()) return true;
        var all = new HashSet<T>(values);
        all.addAll(alternatives);
        T winner = best.apply(all);
        return winner == null ? values.isEmpty() : values.contains(winner);
    }

    private record Field(int id, long number, byte[] bytes) {}

    private static final class Message {
        final List<Field> fields;
        Message(List<Field> fields) { this.fields = fields; }

        static Message read(byte[] bytes) throws IOException {
            if (bytes.length > Catalog.LIMIT) throw new IOException(UiText.get(R.string.copy_apks_toc_pb_is_too_large_42, "APKS toc.pb 过大"));
            ByteBuffer input = ByteBuffer.wrap(bytes);
            var fields = new ArrayList<Field>();
            while (input.hasRemaining()) {
                long tag = varint(input);
                int id = (int) (tag >>> 3);
                if (id <= 0 || tag < 0 || tag > 0xffffffffL || fields.size() >= 20_000) throw malformed();
                switch ((int) tag & 7) {
                    case 0 -> fields.add(new Field(id, varint(input), null));
                    case 1 -> skip(input, 8);
                    case 2 -> {
                        long length = varint(input);
                        if (length < 0 || length > input.remaining()) throw malformed();
                        byte[] data = new byte[(int) length];
                        input.get(data);
                        fields.add(new Field(id, 0, data));
                    }
                    case 5 -> skip(input, 4);
                    default -> throw malformed();
                }
            }
            return new Message(fields);
        }

        private static void skip(ByteBuffer in, int bytes) throws IOException {
            if (in.remaining() < bytes) throw malformed();
            in.position(in.position() + bytes);
        }

        private static long varint(ByteBuffer in) throws IOException {
            long result = 0;
            for (int shift = 0; shift < 64 && in.hasRemaining(); shift += 7) {
                int data = in.get() & 255;
                if (shift == 63 && (data & 0xfe) != 0) throw malformed();
                result |= (long) (data & 127) << shift;
                if (data < 128) return result;
            }
            throw malformed();
        }

        void only(Set<Integer> allowed) throws IOException {
            if (fields.stream().anyMatch(field -> !allowed.contains(field.id()))) {
                throw new IOException(UiText.get(R.string.copy_apks_contains_targeting_conditions_that_c_47, "APKS 含无法可靠匹配的目标条件"));
            }
        }

        boolean has(int id) { return fields.stream().anyMatch(field -> field.id() == id); }

        private List<Field> values(int id) {
            var found = new ArrayList<Field>();
            for (Field field : fields) if (field.id() == id) found.add(field);
            return found;
        }

        long integer(int id) throws IOException {
            var found = values(id);
            if (found.isEmpty()) return 0;
            if (found.size() != 1 || found.get(0).bytes() != null || found.get(0).number() < 0) throw malformed();
            return found.get(0).number();
        }

        private byte[] blob(Field field) throws IOException {
            if (field.bytes() == null) throw malformed();
            return field.bytes();
        }

        List<Message> messages(int id) throws IOException {
            var result = new ArrayList<Message>();
            for (Field item : values(id)) result.add(read(blob(item)));
            return result;
        }

        Message message(int id) throws IOException {
            var found = messages(id);
            if (found.size() > 1) throw malformed();
            return found.isEmpty() ? new Message(List.of()) : found.get(0);
        }

        List<String> strings(int id) throws IOException {
            var result = new ArrayList<String>();
            for (Field field : values(id)) result.add(StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(blob(field))).toString());
            return result;
        }

        String string(int id) throws IOException {
            var found = strings(id);
            if (found.size() > 1) throw malformed();
            return found.isEmpty() ? "" : found.get(0);
        }

        private static IOException malformed() { return new IOException(UiText.get(R.string.copy_invalid_apks_toc_pb_field_format_41, "APKS toc.pb 字段格式无效")); }
    }
}
