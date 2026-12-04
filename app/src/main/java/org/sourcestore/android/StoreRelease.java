package org.sourcestore.android;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;

final class StoreRelease {
    static final String REPOSITORY = "https://github.com/BillBlueInnit/SourceStore";
    static final String RELEASES = REPOSITORY + "/releases";
    private static final String ENDPOINT = "https://api.github.com/repos/BillBlueInnit/SourceStore/releases/latest";
    private static final Pattern STABLE = Pattern.compile("[vV]?([0-9]{1,9})\\.([0-9]{1,9})\\.([0-9]{1,9})(?:\\+[A-Za-z0-9.-]+)?");

    record Release(String version, String page, boolean newer) {}

    static Release check(String installed, Network.Transfer transfer) throws IOException {
        byte[] body = Network.bytes(ENDPOINT, "api.github.com"::equals, transfer, "SourceStore/0.3.0", Catalog.LIMIT);
        try {
            var data = Catalog.JSON.fromJson(new String(body, StandardCharsets.UTF_8), com.google.gson.JsonObject.class);
            boolean stable = data != null && data.has("draft") && !data.get("draft").getAsBoolean()
                    && data.has("prerelease") && !data.get("prerelease").getAsBoolean();
            if (!stable) throw new IllegalArgumentException("收到的发布不是正式版本");
            String tag = Catalog.string(data, "tag_name");
            String link = Catalog.string(data, "html_url");
            var address = Network.https(link);
            if (!address.host().equals("github.com") || !link.startsWith(RELEASES + "/tag/")) {
                throw new IllegalArgumentException("GitHub 返回的版本链接无法确认");
            }
            return new Release(tag, link, compare(tag, installed) > 0);
        } catch (RuntimeException error) {
            throw new IOException("无法读取 SourceStore 的 GitHub 发布版本", error);
        }
    }

    static int compare(String first, String second) {
        List<Integer> left = parts(first);
        List<Integer> right = parts(second);
        for (int index = 0; index < left.size(); index++) {
            int order = Integer.compare(left.get(index), right.get(index));
            if (order != 0) return order;
        }
        return 0;
    }

    private static List<Integer> parts(String value) {
        var version = STABLE.matcher(value);
        if (!version.matches()) throw new IllegalArgumentException("版本标签须采用 v主版本.次版本.修订号");
        return List.of(Integer.parseInt(version.group(1)), Integer.parseInt(version.group(2)), Integer.parseInt(version.group(3)));
    }
}
