package org.sourcestore.android;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class SplitSelector {
    static final List<String> ABIS = List.of("armeabi", "armeabi-v7a", "arm64-v8a", "x86",
            "x86_64", "mips", "mips64", "riscv64");
    private static final Map<String, Integer> DENSITY = Map.of("ldpi", 120, "mdpi", 160,
            "tvdpi", 213, "hdpi", 240, "xhdpi", 320, "xxhdpi", 480, "xxxhdpi", 640);

    record Device(List<String> abis, int sdk, int dpi, Set<String> languages) {}
    record Manifest(String split, String owner, boolean feature, boolean requiresSplits,
                    Set<String> dependencies, Set<String> requiredTypes, Set<String> providedTypes,
                    Set<String> nativeAbis, int minSdk) {}

    static <T> List<T> select(Map<T, Manifest> manifests, Device device, boolean fromToc) throws IOException {
        var byName = new LinkedHashMap<String, T>();
        for (var item : manifests.entrySet()) {
            if (byName.putIfAbsent(item.getValue().split(), item.getKey()) != null) {
                throw new IOException(UiText.get(R.string.copy_duplicate_split_id_591, "重复的 split ID ") + item.getValue().split());
            }
        }
        T base = byName.get("");
        if (base == null) throw new IOException(UiText.get(R.string.copy_missing_base_apk_539, "缺少 base APK"));
        var selected = new ArrayList<T>();
        selected.add(base);

        var configByModule = new LinkedHashMap<String, List<T>>();
        for (var item : manifests.entrySet()) {
            var part = item.getValue();
            if (part.split().isEmpty()) continue;
            if (part.feature() || fromToc) {
                selected.add(item.getKey());
                continue;
            }
            configByModule.computeIfAbsent(part.owner(), unused -> new ArrayList<>()).add(item.getKey());
        }
        for (var group : configByModule.entrySet()) {
            var abi = new LinkedHashMap<String, T>();
            var density = new LinkedHashMap<Integer, T>();
            for (T key : group.getValue()) {
                var part = manifests.get(key);
                String prefix = part.owner().isEmpty() ? "config." : part.owner() + ".config.";
                if (!part.split().startsWith(prefix)) throw new IOException(UiText.get(R.string.copy_unable_to_identify_split_purpose_385, "无法识别 split 用途 ") + part.split());
                String selector = part.split().substring(prefix.length());
                String cpu = selector.replace("arm64_v8a", "arm64-v8a").replace("armeabi_v7a", "armeabi-v7a");
                Integer dpi = DENSITY.get(selector);
                if (ABIS.contains(cpu)) {
                    if (abi.putIfAbsent(cpu, key) != null) throw new IOException(UiText.get(R.string.copy_duplicate_abi_split_30, "ABI split 重复"));
                } else if (dpi != null) {
                    if (density.putIfAbsent(dpi, key) != null) throw new IOException(UiText.get(R.string.copy_duplicate_density_split_256, "密度 split 重复"));
                } else if (selector.matches("[a-z]{2,3}")) {
                    if (device.languages().contains(selector)) selected.add(key);
                } else if (selector.matches("[a-z]{2,3}_r[A-Z]{2}")) {
                    if (device.languages().contains(selector.substring(0, selector.indexOf('_')))) selected.add(key);
                } else {
                    throw new IOException(UiText.get(R.string.copy_unable_to_reliably_match_config_split_381, "无法可靠匹配配置 split ") + part.split());
                }
            }
            if (!abi.isEmpty()) {
                String preferred = preferredAbi(abi.keySet(), device);
                if (preferred == null) throw new IOException(UiText.get(R.string.copy_no_split_packages_compatible_with_device_472, "没有与设备 ABI 兼容的拆分包"));
                selected.add(abi.get(preferred));
            }
            if (!density.isEmpty()) selected.add(density.get(preferredDensity(density.keySet(), device.dpi())));
        }
        validate(manifests, selected, device);
        return List.copyOf(selected);
    }

    static String preferredAbi(Collection<String> possible, Device device) {
        for (String abi : device.abis()) if (possible.contains(abi)) return abi;
        return null;
    }

    // Android's density matching gives higher-density inputs a preference when scaling down.
    static int preferredDensity(Collection<Integer> possible, int deviceDpi) {
        int above = Integer.MAX_VALUE;
        int below = 0;
        for (int dpi : possible) {
            if (dpi >= deviceDpi) above = Math.min(dpi, above);
            if (dpi <= deviceDpi) below = Math.max(dpi, below);
        }
        if (above == Integer.MAX_VALUE) return below;
        if (below == 0 || above == deviceDpi) return above;
        return ((2L * below - deviceDpi) * above > (long) deviceDpi * deviceDpi) ? below : above;
    }

    private static <T> void validate(Map<T, Manifest> all, List<T> selected, Device device) throws IOException {
        var ids = new LinkedHashSet<String>();
        var required = new LinkedHashSet<String>();
        var provided = new LinkedHashSet<String>();
        Set<String> commonAbis = new LinkedHashSet<>(device.abis());
        for (T key : selected) {
            var part = all.get(key);
            ids.add(part.split());
            provided.addAll(part.providedTypes());
            required.addAll(part.requiredTypes());
            if (part.minSdk() > device.sdk()) throw new IOException(UiText.get(R.string.copy_split_package_requires_android_api_348, "拆分包要求 Android API ") + part.minSdk());
            if (!part.nativeAbis().isEmpty()) commonAbis.retainAll(part.nativeAbis());
            if (commonAbis.isEmpty()) {
                throw new IncompatibleAbi(device.abis(), selected.stream().map(all::get)
                        .flatMap(manifest -> manifest.nativeAbis().stream()).distinct().sorted()
                        .collect(java.util.stream.Collectors.toList()));
            }
            if (part.requiresSplits() && selected.size() < 2) throw new IOException(UiText.get(R.string.copy_apk_declares_split_components_missing_fro_31, "APK 声明需要拆分组件，归档缺失"));
        }
        for (T key : selected) {
            var part = all.get(key);
            if (!ids.contains(part.owner()) || !ids.containsAll(part.dependencies())) {
                throw new IOException(UiText.get(R.string.copy_split_package_is_missing_parent_or_requir_347, "拆分包缺少所属或依赖组件 ") + part.split());
            }
        }
        if (!provided.containsAll(required)) {
            required.removeAll(provided);
            throw new IOException(UiText.get(R.string.copy_missing_required_split_type_540, "缺少必需的 split 类型 ") + String.join("、", required));
        }
    }

    static final class IncompatibleAbi extends IOException {
        IncompatibleAbi(List<String> device, List<String> apk) {
            super(UiText.get(R.string.copy_package_is_incompatible_with_the_device_s_620, "安装包与设备的 CPU 架构不兼容。设备支持：") + String.join(", ", device)
                    + UiText.get(R.string.copy_package_contains_637, "；安装包包含：") + String.join(", ", apk));
        }
    }
}
