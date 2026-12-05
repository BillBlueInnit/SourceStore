package org.sourcestore.android;

import com.android.apksig.apk.ApkUtils;
import com.android.apksig.internal.apk.AndroidBinXmlParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipFile;

final class ApkManifest {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";
    record Identity(String packageName, long versionCode, String versionName, SplitSelector.Manifest split) {}

    static Identity read(File file) throws Exception {
        Set<String> abis = new HashSet<>();
        byte[] bytes;
        try (var zip = new ZipFile(file)) {
            var manifest = zip.getEntry("AndroidManifest.xml");
            if (manifest == null || manifest.getSize() < 1 || manifest.getSize() > Catalog.LIMIT) {
                throw new IOException(UiText.get(R.string.copy_apk_is_missing_a_valid_androidmanifest_xm_38, "APK 缺少有效 AndroidManifest.xml"));
            }
            try (var input = zip.getInputStream(manifest); var output = new ByteArrayOutputStream()) {
                Network.copy(input, output, Catalog.LIMIT, new Network.Transfer(null), manifest.getSize());
                bytes = output.toByteArray();
            }
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                String path = entries.nextElement().getName();
                String abi = nativeAbi(path);
                if (abi != null) abis.add(abi);
            }
        }

        var buffer = ByteBuffer.wrap(bytes);
        long version = ApkUtils.getLongVersionCodeFromBinaryAndroidManifest(buffer.duplicate());
        int sdk = ApkUtils.getMinSdkVersionFromBinaryAndroidManifest(buffer.duplicate());
        var xml = new AndroidBinXmlParser(buffer);
        String packageName = "", name = "", split = "", owner = "";
        boolean feature = false, requiresSplits = false;
        var dependencies = new HashSet<String>();
        var requiredTypes = new HashSet<String>();
        var providedTypes = new HashSet<String>();

        for (int event; (event = xml.next()) != AndroidBinXmlParser.EVENT_END_DOCUMENT;) {
            if (event != AndroidBinXmlParser.EVENT_START_ELEMENT) continue;
            if (xml.getDepth() == 1 && xml.getName().equals("manifest")) {
                packageName = string(xml, "package", "");
                name = string(xml, "versionName", ANDROID);
                split = string(xml, "split", "");
                owner = string(xml, "configForSplit", "");
                if (owner.isEmpty()) owner = string(xml, "configForSplit", ANDROID);
                feature = bool(xml, "isFeatureSplit", ANDROID);
                requiresSplits = bool(xml, "isSplitRequired", ANDROID);
                addTypes(requiredTypes, string(xml, "requiredSplitTypes", ANDROID));
                addTypes(providedTypes, string(xml, "splitTypes", ANDROID));
            }
            if (xml.getDepth() == 2 && xml.getName().equals("uses-split")) {
                String dependency = string(xml, "name", ANDROID);
                if (!dependency.isEmpty()) dependencies.add(dependency);
            }
            if (xml.getDepth() == 2 && xml.getName().equals("application")) {
                requiresSplits |= bool(xml, "isSplitRequired", ANDROID);
                addTypes(requiredTypes, string(xml, "requiredSplitTypes", ANDROID));
                addTypes(providedTypes, string(xml, "splitTypes", ANDROID));
            }
            if (xml.getDepth() == 3 && xml.getName().equals("meta-data")
                    && string(xml, "name", ANDROID).equals("com.android.vending.splits.required")) {
                requiresSplits |= bool(xml, "value", ANDROID);
            }
        }
        if (!Catalog.packageName(packageName) || version <= 0 || !split.matches("[A-Za-z0-9_.]*")
                || !owner.matches("[A-Za-z0-9_.]*") || split.equals(owner) && !split.isEmpty()) {
            throw new IOException(UiText.get(R.string.copy_invalid_apk_package_name_version_or_split_37, "APK 的包名、版本或 split 清单无效"));
        }
        return new Identity(packageName, version, name, new SplitSelector.Manifest(split, owner, feature,
                requiresSplits, Set.copyOf(dependencies), Set.copyOf(requiredTypes), Set.copyOf(providedTypes),
                Set.copyOf(abis), sdk));
    }

    static String nativeAbi(String entry) {
        if (!entry.startsWith("lib/") || !entry.endsWith(".so")) return null;
        int separator = entry.indexOf('/', 4);
        if (separator < 5 || entry.indexOf('/', separator + 1) >= 0) return null;
        String abi = entry.substring(4, separator);
        String name = entry.substring(separator + 1);
        return SplitSelector.ABIS.contains(abi) && name.startsWith("lib") && name.length() > 6 ? abi : null;
    }

    private static void addTypes(Set<String> output, String value) {
        for (String item : value.split(",")) if (!item.trim().isEmpty()) output.add(item.trim());
    }

    private static int attr(AndroidBinXmlParser xml, String name, String namespace) throws Exception {
        for (int i = 0; i < xml.getAttributeCount(); i++) {
            if (name.equals(xml.getAttributeName(i)) && namespace.equals(xml.getAttributeNamespace(i))) return i;
        }
        return -1;
    }

    private static String string(AndroidBinXmlParser xml, String name, String namespace) throws Exception {
        int i = attr(xml, name, namespace);
        return i < 0 || xml.getAttributeValueType(i) == AndroidBinXmlParser.VALUE_TYPE_REFERENCE
                ? "" : xml.getAttributeStringValue(i);
    }

    private static boolean bool(AndroidBinXmlParser xml, String name, String namespace) throws Exception {
        int i = attr(xml, name, namespace);
        return i >= 0 && xml.getAttributeValueType(i) == AndroidBinXmlParser.VALUE_TYPE_BOOLEAN
                && xml.getAttributeBooleanValue(i);
    }
}
