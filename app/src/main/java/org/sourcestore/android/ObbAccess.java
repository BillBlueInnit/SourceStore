package org.sourcestore.android;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Objects;

final class ObbAccess {
    static boolean allowedTree(Uri tree, String packageName) {
        if (Build.VERSION.SDK_INT > 29 || tree == null || !DocumentsContract.isTreeUri(tree)
                || !"com.android.externalstorage.documents".equals(tree.getAuthority())) return false;
        String document = DocumentsContract.getTreeDocumentId(tree);
        return document.matches("[A-Za-z0-9_-]+:Android/obb/" + java.util.regex.Pattern.quote(packageName));
    }

    static String finish(Context context, File stage, String packageName, String note, Uri tree) {
        if (note.isEmpty() || !allowedTree(tree, packageName)) return note;
        File[] obbs = new File(stage, "obb").listFiles(File::isFile);
        if (obbs == null || obbs.length == 0) return note;

        var resolver = context.getContentResolver();
        var created = new ArrayList<Uri>();
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            var dir = DocumentsContract.buildDocumentUriUsingTree(tree, id);
            var children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
            var existing = new java.util.HashSet<String>();
            try (var cursor = resolver.query(children, new String[]{"_display_name"}, null, null, null)) {
                if (cursor == null) throw new IOException(UiText.get(R.string.copy_unable_to_check_target_directory_382, "无法检查目标目录"));
                while (cursor.moveToNext()) existing.add(cursor.getString(0));
            }
            for (File obb : obbs) {
                if (existing.contains(obb.getName())) throw new IOException(UiText.get(R.string.copy_obb_with_the_same_name_already_exists_at_498, "目标已有同名 OBB，保留原文件"));
                var dest = DocumentsContract.createDocument(resolver, dir, "application/octet-stream", obb.getName());
                if (dest == null) throw new IOException(UiText.get(R.string.copy_file_provider_refused_to_create_obb_369, "文件提供方拒绝创建 OBB"));
                created.add(dest);
                if (!obb.getName().equals(LocalFiles.name(context, dest))) throw new IOException(UiText.get(R.string.copy_file_provider_changed_the_obb_filename_370, "文件提供方更改了 OBB 文件名"));
                try (var input = Files.newInputStream(obb.toPath());
                     var out = Objects.requireNonNull(resolver.openOutputStream(dest, "w"))) {
                    Network.copy(input, out, ZipGuard.MAX_EXPANDED, new Network.Transfer(null), obb.length());
                }
            }
            return UiText.get(R.string.copy_obb_written_to_android_obb_67, "OBB 已写入 Android/obb/") + packageName + "/";
        } catch (Exception error) {
            for (Uri file : created) {
                try {
                    DocumentsContract.deleteDocument(resolver, file);
                } catch (Exception ignored) {
                    // Provider may have revoked write access during the operation.
                }
            }
            return note + UiText.get(R.string.copy_write_failed_93, "\n写入失败 · ") + MainActivity.message(error);
        }
    }
}
