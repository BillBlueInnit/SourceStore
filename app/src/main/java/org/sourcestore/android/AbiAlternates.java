package org.sourcestore.android;

import android.content.Context;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

final class AbiAlternates {
    private static final String BILI_32_BIT = "d59f742bf61276c53eb62db06b56db6cf905a808137a6ae42f1bd460e1eb8fa6";
    private volatile List<Catalog.App> indexed;

    Catalog.App find(Context context, Catalog.App primary) {
        var alternatives = indexed;
        if (alternatives == null) {
            try (var input = context.getAssets().open("abi-alternates.json");
                 var output = new java.io.ByteArrayOutputStream()) {
                Network.copy(input, output, Catalog.LIMIT, new Network.Transfer(null), -1);
                alternatives = Catalog.parse(new String(output.toByteArray(), StandardCharsets.UTF_8)).apps();
            } catch (IOException | RuntimeException error) {
                alternatives = List.of();
            }
            indexed = alternatives;
        }
        var now = Instant.now();
        Catalog.App best = null;
        for (var app : alternatives) {
            if (!app.packageName().equals(primary.packageName()) || app.sourceUrl().equals(primary.sourceUrl())
                    || !Signatures.matches(app.certificates(), primary.certificates())
                    || !app.validUntil().isEmpty() && !now.isBefore(Instant.parse(app.validUntil()))) continue;
            if (best == null || app.versionCode() > best.versionCode()) best = app;
        }
        return best;
    }

    static boolean preferKnownCompatible(Catalog.App primary, Catalog.App alternate, List<String> device) {
        return alternate != null && primary.artifact() != null && BILI_32_BIT.equals(primary.artifact().sha256())
                && "vivo".equals(alternate.sourceType()) && device.contains("arm64-v8a")
                && !device.contains("armeabi-v7a") && !device.contains("x86");
    }
}
