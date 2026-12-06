package org.sourcestore.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import com.android.apksig.ApkVerifier;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class Apks {
    record Part(File file, String packageName, long versionCode, String versionName, List<String> certificates,
                List<String> previousSigners, SplitSelector.Manifest manifest) {}
    record Prepared(File stage, List<Part> parts, String note, String releaseLabel) {
        Part base() { return parts.get(0); }
    }

    static long code(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : Integer.toUnsignedLong(info.versionCode);
    }

    static PackageInfo installed(Context context, String name, int flags) {
        try {
            return context.getPackageManager().getPackageInfo(name, flags);
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            return null;
        }
    }

    static Part inspect(Context context, File file) throws Exception {
        var identity = ApkManifest.read(file);
        if (identity.split().minSdk() > Build.VERSION.SDK_INT) {
            throw new IOException(UiText.get(R.string.copy_apk_requires_android_api_39, "APK 要求 Android API ") + identity.split().minSdk());
        }
        var result = new ApkVerifier.Builder(file).setMinCheckedPlatformVersion(Build.VERSION.SDK_INT)
                .setMaxCheckedPlatformVersion(Build.VERSION.SDK_INT).build().verify();
        if (!result.isVerified()) throw new IOException(UiText.get(R.string.copy_apk_integrity_or_signature_verification_f_34, "APK 完整性或签名验证失败"));
        var pins = new ArrayList<String>();
        for (var certificate : result.getSignerCertificates()) {
            pins.add(Signatures.hex(Signatures.sha256().digest(certificate.getEncoded())));
        }
        var previous = new ArrayList<String>();
        var lineage = result.getSigningCertificateLineage();
        if (lineage != null && pins.size() == 1) {
            for (var cert : lineage.getCertificatesInLineage()) {
                if (lineage.getSignerCapabilities(cert).hasInstalledData()) {
                    previous.add(Signatures.hex(Signatures.sha256().digest(cert.getEncoded())));
                }
            }
        }
        String versionName = identity.versionName();
        if (versionName.isEmpty() && identity.split().split().isEmpty()) {
            var info = context.getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), 0);
            if (info != null && info.versionName != null) versionName = info.versionName;
        }
        if (versionName.isEmpty()) versionName = Long.toString(identity.versionCode());
        return new Part(file, identity.packageName(), identity.versionCode(), versionName, Signatures.normalize(pins),
                List.copyOf(previous), identity.split());
    }

    static void checkInstalled(Context context, Part candidate) throws IOException {
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo installed = installed(context, candidate.packageName(), flags);
        if (installed == null) return; // PackageInstaller still enforces update identity if Android hides the package.
        if (candidate.versionCode() < code(installed)) throw new IOException(UiText.get(R.string.copy_downgrade_install_rejected_287, "已拒绝降级安装"));
        List<String> pins = installedSigners(installed);
        if (!Signatures.matches(pins, candidate.certificates())
                && !(Build.VERSION.SDK_INT >= 28 && pins.size() == 1 && candidate.certificates().size() == 1
                && candidate.previousSigners().contains(pins.get(0)))) {
            throw new IOException(UiText.get(R.string.copy_download_signature_differs_from_installed_139, "下载签名与已安装应用不同，已停止覆盖"));
        }
    }

    static boolean matchesChannel(List<String> expected, Part part) {
        if (Signatures.matches(expected, part.certificates())) return true;
        if (part.certificates().size() == 1 && !part.previousSigners().isEmpty()) {
            var lineage = new ArrayList<>(part.certificates());
            lineage.addAll(part.previousSigners());
            return Signatures.matches(expected, lineage);
        }
        return false;
    }

    static List<String> installedSigners(PackageInfo installed) {
        Signature[] signatures = Build.VERSION.SDK_INT >= 28
                ? installed.signingInfo == null ? null : installed.signingInfo.getApkContentsSigners()
                : installed.signatures;
        List<String> pins = new ArrayList<>();
        if (signatures != null) {
            for (Signature signature : signatures) {
                pins.add(Signatures.hex(Signatures.sha256().digest(signature.toByteArray())));
            }
        }
        return pins;
    }

    static Prepared download(Context context, Catalog.App app, Network.Transfer transfer) throws Exception {
        return download(context, app, transfer, new File(context.getFilesDir(), "staging"), null);
    }

    static Prepared download(Context context, Catalog.App app, Network.Transfer transfer, File directory,
                              Runnable onVerify) throws Exception {
        if (!app.trusted()) throw new IOException(UiText.get(R.string.copy_missing_channel_certificate_fingerprint_p_544, "缺少渠道证书指纹，请先核对发布者的签名"));
        boolean officialGame = Sources.officialGame(app);
        long limit = officialGame ? gameLimitGiB(context) * Network.MAX_APK : Network.MAX_APK;
        var resolved = Sources.resolve(app, transfer);
        File stage = newStage(directory);
        try {
            File file = new File(stage, "base.apk");
            var digest = Signatures.sha256();
            try (var response = Network.open(resolved.url(), resolved.allowed(), transfer, "SourceStore/0.1", officialGame);
                 var output = new java.security.DigestOutputStream(Files.newOutputStream(file.toPath()), digest)) {
                var body = response.body();
                if (body == null) throw new IOException(context.getString(R.string.copy_unsupported_apk_size_33));
                if (body.contentLength() > limit) throw new IOException(officialGame
                        ? context.getString(R.string.official_game_apk_over_limit, limit / Network.MAX_APK)
                        : context.getString(R.string.copy_unsupported_apk_size_33));
                if (body.contentLength() > stage.getUsableSpace()) {
                    throw new IOException(context.getString(R.string.copy_installation_failed_insufficient_device_s_238));
                }
                Network.copy(body.byteStream(), output, limit, transfer, body.contentLength());
            }
            transfer.ensureActive();
            if (onVerify != null) onVerify.run();
            Part part = inspect(context, file);
            if (!part.packageName().equals(app.packageName())) throw new IOException(UiText.get(R.string.copy_downloaded_apk_package_name_does_not_matc_133, "下载 APK 的包名与目录不符"));
            if (part.versionCode() < app.versionCode()) throw new IOException(UiText.get(R.string.copy_source_returned_an_apk_lower_than_the_ver_429, "来源返回低于已验证版本的 APK"));
            if (resolved.declaredVersion() > 0 && (part.versionCode() != resolved.declaredVersion()
                    || !part.versionName().equals(resolved.label()))) {
                throw new IOException(UiText.get(R.string.copy_apk_version_does_not_match_source_metadat_36, "APK 版本与来源元数据不符"));
            }
            if (!matchesChannel(app.certificates(), part)) {
                throw new IOException(UiText.get(R.string.copy_signature_changed_or_unknown_catalog_inst_516, "签名变更或未知签名，已拒绝目录安装"));
            }
            var artifact = app.artifact();
            if (artifact != null && artifact.versionCode() == part.versionCode()
                    && (artifact.sizeBytes() != file.length() || !artifact.sha256().equals(Signatures.hex(digest.digest())))) {
                throw new IOException(UiText.get(R.string.copy_this_apk_version_does_not_match_the_verif_569, "该版本 APK 与已验证制品摘要不符"));
            }
            checkInstalled(context, part);
            SplitSelector.select(Map.of(part, part.manifest()), LocalFiles.device(context), true);
            transfer.ensureActive();
            IconImages.rememberArchive(context, app, file);
            return new Prepared(stage, List.of(part), "", resolved.label());
        } catch (Exception error) {
            discard(stage);
            throw error;
        }
    }

    static int gameLimitGiB(Context context) {
        int limit = StoreRepository.preferences(context).getInt(StoreRepository.GAME_APK_LIMIT, Network.DEFAULT_GAME_APK_GIB);
        return Math.max(1, Math.min(Network.MAX_GAME_APK_GIB, limit));
    }

    static File newStage(Context context) throws IOException {
        return newStage(new File(context.getFilesDir(), "staging"));
    }

    private static File newStage(File parent) throws IOException {
        var child = new File(parent, UUID.randomUUID().toString());
        Files.createDirectories(child.toPath());
        return child;
    }

    static Prepared moveToInstallStage(Context context, Prepared prepared) throws IOException {
        var parent = new File(context.getFilesDir(), "staging");
        Files.createDirectories(parent.toPath());
        var stage = new File(parent, prepared.stage().getName());
        var parts = new ArrayList<Part>();
        for (Part entry : prepared.parts()) {
            parts.add(new Part(new File(stage, entry.file().getName()), entry.packageName(), entry.versionCode(),
                    entry.versionName(), entry.certificates(), entry.previousSigners(), entry.manifest()));
        }
        Files.move(prepared.stage().toPath(), stage.toPath());
        return new Prepared(stage, List.copyOf(parts), prepared.note(), prepared.releaseLabel());
    }

    static void discard(File file) {
        var children = file.listFiles();
        if (children != null) for (File child : children) discard(child);
        file.delete();
    }
}
