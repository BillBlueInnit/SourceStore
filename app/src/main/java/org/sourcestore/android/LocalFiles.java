package org.sourcestore.android;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import androidx.core.content.ContextCompat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

final class LocalFiles {
    private static final Set<String> EXTENSIONS = Set.of("apk", "apks", "xapk", "apkm");
    record Document(Uri uri, String name) {}
    record Scan(List<Document> files, boolean truncated) {}
    record StorageFile(File file, String relativePath, String name, long sizeBytes) {}
    record StorageScan(List<StorageFile> files, boolean truncated) {}

    static boolean hasAllFilesAccess(Context context) {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    static StorageScan scanExternalStorage(Network.Transfer transfer) throws IOException {
        File root = Environment.getExternalStorageDirectory();
        if (root == null || !root.isDirectory()) throw new IOException(UiText.get(R.string.copy_unable_to_access_shared_storage_sdcard_384, "无法访问共享存储分区 /sdcard"));
        String rootPath = root.getAbsolutePath();
        var results = new ArrayList<StorageFile>();
        var queue = new ArrayDeque<File>();
        var depths = new ArrayDeque<Integer>();
        queue.add(root);
        depths.add(0);
        int visited = 0;
        boolean truncated = false;
        while (!queue.isEmpty()) {
            transfer.ensureActive();
            File dir = queue.remove();
            int depth = depths.remove();
            File[] children = dir.listFiles();
            if (children == null) continue;
            for (File child : children) {
                transfer.ensureActive();
                if (++visited > 60_000) {
                    truncated = true;
                    break;
                }
                String name = child.getName();
                if (Files.isSymbolicLink(child.toPath())) continue;
                if (child.isDirectory()) {
                    if (depth >= 8) continue;
                    // Skip thumbnails / unreadable system cache directories to keep full /sdcard scan fast.
                    if (name.equals(".thumbnails") || (depth == 1 && dir.getName().equals("Android")
                            && (name.equals("obb") || name.equals("data")))) continue;
                    queue.add(child);
                    depths.add(depth + 1);
                } else if (child.isFile() && EXTENSIONS.contains(extension(name))) {
                    if (results.size() >= 3_000) {
                        truncated = true;
                        break;
                    }
                    String abs = child.getAbsolutePath();
                    String rel = abs.startsWith(rootPath + "/") ? "/sdcard/" + abs.substring(rootPath.length() + 1) : abs;
                    results.add(new StorageFile(child, rel, name, child.length()));
                }
            }
            if (truncated) break;
        }
        results.sort(Comparator.comparing(StorageFile::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(StorageFile::relativePath));
        return new StorageScan(List.copyOf(results), truncated);
    }

    static Apks.Prepared prepareFile(Context context, File file, Network.Transfer transfer) throws Exception {
        if (file == null || !file.isFile()) throw new IOException(UiText.get(R.string.copy_package_file_does_not_exist_or_is_unreada_234, "安装包文件不存在或不可读取"));
        String ext = extension(file.getName());
        if (!EXTENSIONS.contains(ext)) throw new IOException(UiText.get(R.string.copy_unsupported_package_format_140, "不支持此安装包格式"));
        return prepareStream(context, ext, transfer, out -> {
            try (var input = Files.newInputStream(file.toPath())) {
                Network.copy(input, out, ext.equals("apk") ? Network.MAX_APK : ZipGuard.MAX_EXPANDED, transfer, file.length());
            }
        });
    }

    static void deleteScannedFile(StorageFile selected) throws IOException {
        File root = Environment.getExternalStorageDirectory().getCanonicalFile();
        File path = selected.file();
        if (Files.isSymbolicLink(path.toPath()) || !path.getCanonicalFile().toPath().startsWith(root.toPath())
                || !EXTENSIONS.contains(extension(path.getName())) || !path.isFile()) {
            throw new IOException(UiText.get(R.string.copy_only_scanned_packages_in_shared_storage_c_619, "只能删除扫描选中的共享存储安装包"));
        }
        Files.delete(path.toPath());
    }

    static String name(Context context, Uri uri) {
        try (var cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        } catch (RuntimeException ignored) {
            // Some share providers expose the stream only.
        }
        return UiText.get(R.string.copy_package_232, "安装包");
    }

    static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    static Scan scan(Context context, Uri tree, Network.Transfer transfer) throws IOException {
        var visited = new HashSet<String>();
        var pending = new ArrayDeque<String>();
        var results = new ArrayList<Document>();
        pending.add(DocumentsContract.getTreeDocumentId(tree));
        var resolver = context.getContentResolver();
        int entries = 0;
        while (!pending.isEmpty() && entries < 3_000) {
            transfer.ensureActive();
            String parent = pending.remove();
            if (!visited.add(parent)) continue;
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
            try (var cursor = resolver.query(children, new String[]{"document_id", "_display_name", "mime_type"},
                    null, null, null)) {
                if (cursor == null) continue;
                while (entries < 3_000 && cursor.moveToNext()) {
                    transfer.ensureActive();
                    entries++;
                    String id = cursor.getString(0), name = cursor.getString(1);
                    if ("vnd.android.document/directory".equals(cursor.getString(2))) {
                        if (id != null) pending.add(id);
                    } else if (id != null && name != null && EXTENSIONS.contains(extension(name))) {
                        results.add(new Document(DocumentsContract.buildDocumentUriUsingTree(tree, id), name));
                    }
                }
            }
        }
        results.sort(Comparator.comparing(Document::name, String.CASE_INSENSITIVE_ORDER));
        return new Scan(List.copyOf(results), entries == 3_000);
    }

    static SplitSelector.Device device(Context context) {
        var locales = context.getResources().getConfiguration().getLocales();
        var languages = new HashSet<String>();
        for (int i = 0; i < locales.size(); i++) languages.add(locales.get(i).getLanguage());
        return new SplitSelector.Device(List.of(Build.SUPPORTED_ABIS), Build.VERSION.SDK_INT,
                context.getResources().getDisplayMetrics().densityDpi, languages);
    }

    static Apks.Prepared prepare(Context context, Uri uri, String name, Network.Transfer transfer) throws Exception {
        if (!"content".equals(uri.getScheme())) throw new IOException(UiText.get(R.string.copy_grant_permission_to_read_the_installer_pa_578, "请用系统文件选择器授权读取安装包"));
        String extension = extension(name);
        if (!EXTENSIONS.contains(extension)) {
            if ("application/vnd.android.package-archive".equals(context.getContentResolver().getType(uri))) {
                extension = "apk";
            } else {
                throw new IOException(UiText.get(R.string.copy_unsupported_format_please_select_an_apk_a_143, "不支持此格式。请选择 APK、APKS、XAPK 或普通 ZIP 格式的 APKM"));
            }
        }
        String format = extension;
        return prepareStream(context, format, transfer, out -> {
            try (var input = context.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException(UiText.get(R.string.copy_file_provider_returned_no_content_371, "文件提供方未返回内容"));
                Network.copy(input, out, format.equals("apk") ? Network.MAX_APK : ZipGuard.MAX_EXPANDED, transfer, -1);
            }
        });
    }

    static Apks.Prepared prepareRoot(Context context, RootFiles.FileEntry file, Network.Transfer transfer) throws Exception {
        String ext = extension(file.name());
        if (!EXTENSIONS.contains(ext)) throw new IOException(UiText.get(R.string.copy_unsupported_package_format_140, "不支持此安装包格式"));
        return prepareStream(context, ext, transfer, out -> RootFiles.read(file, transfer, input -> {
            Network.copy(input, out, ext.equals("apk") ? Network.MAX_APK : ZipGuard.MAX_EXPANDED, transfer, -1);
            return null;
        }));
    }

    @FunctionalInterface private interface PackageCopy { void copy(java.io.OutputStream stream) throws Exception; }

    private static Apks.Prepared prepareStream(Context context, String extension, Network.Transfer transfer,
                                               PackageCopy input) throws Exception {
        File stage = Apks.newStage(context);
        try {
            File container = new File(stage, extension.equals("apk") ? "base.apk" : "import." + extension);
            try (var output = Files.newOutputStream(container.toPath())) {
                input.copy(output);
            }
            if (extension.equals("apk")) {
                var part = Apks.inspect(context, container);
                SplitSelector.select(java.util.Map.of(part, part.manifest()), device(context), true);
                Apks.checkInstalled(context, part);
                return new Apks.Prepared(stage, List.of(part), "", "");
            }
            Apks.Prepared prepared = archive(context, stage, container, extension, transfer);
            Files.deleteIfExists(container.toPath());
            return prepared;
        } catch (Exception error) {
            Apks.discard(stage);
            throw error;
        }
    }

    private static Apks.Prepared archive(Context context, File stage, File container, String kind,
                                         Network.Transfer transfer) throws Exception {
        try (var zip = new ZipFile(container)) {
            var index = ZipGuard.index(zip);
            var device = device(context);
            var manifests = new LinkedHashMap<Apks.Part, SplitSelector.Manifest>();
            String declaredPackage = "";
            if (index.containsKey("toc.pb")) {
                var output = new ByteArrayOutputStream();
                var toc = index.get("toc.pb");
                try (var input = zip.getInputStream(toc)) {
                    Network.copy(input, output, Catalog.LIMIT, transfer, toc.getSize());
                }
                var selection = BundleToc.select(output.toByteArray(), device);
                declaredPackage = selection.packageName();
                for (var item : selection.items()) {
                    var part = extractApk(context, zip, index.get(item.path()), stage, manifests.size(), transfer);
                    if (!item.splitId().equals(part.manifest().split())) throw new IOException(UiText.get(R.string.copy_toc_pb_does_not_match_signed_apk_split_id_119, "toc.pb 与签名 APK 的 split ID 不符"));
                    manifests.put(part, part.manifest());
                }
            } else if (kind.equals("apks")) {
                throw new IOException(UiText.get(R.string.copy_apks_is_missing_a_recognizable_toc_pb_art_57, "APKS 缺少可识别的 toc.pb 制品清单"));
            } else {
                for (var item : index.entrySet()) {
                    if (!item.getValue().isDirectory() && item.getKey().toLowerCase(Locale.ROOT).endsWith(".apk")) {
                        var part = extractApk(context, zip, item.getValue(), stage, manifests.size(), transfer);
                        manifests.put(part, part.manifest());
                    }
                }
            }
            if (manifests.isEmpty()) throw new IOException(UiText.get(R.string.copy_unsupported_format_no_readable_apk_in_arc_144, "不支持此格式，归档内没有可读的 APK"));
            var parts = SplitSelector.select(manifests, device, index.containsKey("toc.pb"));
            Apks.Part base = parts.get(0);
            if (!declaredPackage.isEmpty() && !base.packageName().equals(declaredPackage)) {
                throw new IOException(UiText.get(R.string.copy_toc_pb_does_not_match_signed_apk_package_118, "toc.pb 与签名 APK 包名不符"));
            }
            for (var part : manifests.keySet()) {
                if (!base.packageName().equals(part.packageName()) || base.versionCode() != part.versionCode()
                        || !Signatures.matches(base.certificates(), part.certificates())) {
                    throw new IOException(UiText.get(R.string.copy_split_package_name_version_or_signature_m_345, "拆分包的包名、版本或签名不一致"));
                }
                if (!parts.contains(part)) Files.deleteIfExists(part.file().toPath());
            }

            Apks.checkInstalled(context, base);
            var obbPaths = new ArrayList<String>();
            for (var item : index.entrySet()) {
                if (item.getValue().isDirectory() || !item.getKey().toLowerCase(Locale.ROOT).endsWith(".obb")) continue;
                if (obbPaths.size() >= 2) throw new IOException(UiText.get(R.string.copy_xapk_contains_more_than_two_obbs_cannot_r_87, "XAPK 含超过两个 OBB，无法可靠匹配资源"));
                String folder = "Android/obb/" + base.packageName() + "/";
                String path = item.getKey();
                String suffix = path.substring(path.lastIndexOf('/') + 1);
                if (!path.equals(folder + suffix)
                        || !suffix.matches("(?:main|patch)\\.[0-9]+\\." + Pattern.quote(base.packageName()) + "\\.obb")) {
                    throw new IOException(UiText.get(R.string.copy_obb_path_does_not_match_signed_apk_packag_70, "OBB 路径不匹配签名 APK 的包名 ") + base.packageName());
                }
                File file = ZipGuard.within(stage, "obb/" + suffix);
                if (Build.VERSION.SDK_INT <= 29) extract(zip, item.getValue(), file, ZipGuard.MAX_EXPANDED, transfer);
                obbPaths.add(suffix);
            }
            String note = obbPaths.isEmpty() ? "" : UiText.get(R.string.copy_obb_not_ready_required_directory_android_69, "OBB 未就绪。所需目录 Android/obb/") + base.packageName()
                    + UiText.get(R.string.copy_missing_29, "/\n缺少 ") + String.join("、", obbPaths) + UiText.get(R.string.copy_please_use_the_vendor_installer_or_downlo_116, "\n请使用厂商安装器或应用内资源下载。");
            return new Apks.Prepared(stage, parts, note, "");
        } catch (ZipException error) {
            throw new IOException(UiText.get(R.string.copy_unsupported_format_archive_may_be_encrypt_145, "不支持此格式，归档可能加密、损坏或包含不安全路径"), error);
        } catch (IOException error) {
            if (kind.equals("apkm") && error.getMessage() != null && !error.getMessage().startsWith(UiText.get(R.string.copy_unsupported_format_141, "不支持此格式"))) {
                throw new IOException(UiText.get(R.string.copy_unsupported_format_142, "不支持此格式 · ") + error.getMessage(), error);
            }
            throw error;
        }
    }

    private static Apks.Part extractApk(Context context, ZipFile zip, ZipEntry entry, File stage, int index,
                                       Network.Transfer transfer) throws Exception {
        if (entry == null || entry.isDirectory() || index >= 256) throw new IOException(UiText.get(R.string.copy_missing_archive_artifact_file_or_apk_coun_318, "归档制品文件缺失或 APK 数量超限"));
        File file = ZipGuard.within(stage, "part_" + index + ".apk");
        extract(zip, entry, file, Network.MAX_APK, transfer);
        return Apks.inspect(context, file);
    }

    private static void extract(ZipFile zip, ZipEntry entry, File output, long max, Network.Transfer transfer) throws IOException {
        if (entry.getSize() < 1 || entry.getSize() > max) throw new IOException(UiText.get(R.string.copy_invalid_archive_artifact_size_317, "归档制品大小无效"));
        Files.createDirectories(output.getParentFile().toPath());
        try (var input = zip.getInputStream(entry); var dest = Files.newOutputStream(output.toPath())) {
            Network.copy(input, dest, max, transfer, entry.getSize());
        }
    }
}
