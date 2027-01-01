package com.yanchi.playerlatency.mod;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 基于 Modrinth 的模组更新检查：通过 jar 的 SHA1 哈希反查项目并比较最新版本号。
 * CurseForge 查询需要 API Key，暂不内置。
 */
public final class UpdateChecker {
    public static final class Result {
        public String file = "";
        public String modId = "";
        public String name = "";
        public String version = "";
        public String latestVersion = "";
        public boolean updateAvailable = false;
        public String projectTitle = "";
        public String url = "";
        public String error = "";
    }

    private static final String API = "https://api.modrinth.com/v2";

    private UpdateChecker() {
    }

    public static List<Result> check(List<Path> jars) {
        ExecutorService pool = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "kxcs-update-check");
            t.setDaemon(true);
            return t;
        });
        List<Future<Result>> futures = new ArrayList<>();
        for (Path jar : jars) {
            futures.add(pool.submit(() -> checkOne(jar)));
        }
        List<Result> out = new ArrayList<>();
        for (int i = 0; i < futures.size(); i++) {
            try {
                out.add(futures.get(i).get(20, TimeUnit.SECONDS));
            } catch (Exception e) {
                Result r = new Result();
                Path jar = jars.get(i);
                r.file = jar.getFileName().toString();
                r.error = "检查超时或失败: " + e.getMessage();
                out.add(r);
            }
        }
        pool.shutdownNow();
        return out;
    }

    private static Result checkOne(Path jar) {
        Result r = new Result();
        r.file = jar.getFileName().toString();
        ModService.Meta meta = ModService.readMeta(jar);
        r.modId = meta.id == null ? "" : meta.id;
        r.name = meta.name == null ? r.file : meta.name;
        r.version = meta.version == null ? "" : meta.version;
        try {
            String sha1 = sha1(jar);
            String body = get(API + "/version_file/" + sha1 + "?algorithm=sha1");
            if (body == null) {
                r.error = "Modrinth 未收录该文件（可能未发布或为自行构建）";
                return r;
            }
            JsonObject ver = JsonParser.parseString(body).getAsJsonObject();
            String projectId = str(ver, "project_id");
            if (projectId == null || projectId.isEmpty()) {
                r.error = "Modrinth 返回数据缺少 project_id";
                return r;
            }
            String slug = projectId;
            String title = r.name;
            String projBody = get(API + "/project/" + projectId);
            if (projBody != null) {
                JsonObject proj = JsonParser.parseString(projBody).getAsJsonObject();
                String s = str(proj, "slug");
                String t = str(proj, "title");
                if (s != null && !s.isEmpty()) {
                    slug = s;
                }
                if (t != null && !t.isEmpty()) {
                    title = t;
                }
            }
            r.projectTitle = title;
            String versionsBody = get(API + "/project/" + projectId + "/version");
            String latestVer = null;
            String latestId = null;
            String latestDate = null;
            if (versionsBody != null) {
                JsonArray arr = JsonParser.parseString(versionsBody).getAsJsonArray();
                Instant best = null;
                for (JsonElement el : arr) {
                    if (!el.isJsonObject()) {
                        continue;
                    }
                    JsonObject vo = el.getAsJsonObject();
                    Instant date = parseInstant(str(vo, "date_published"));
                    String vn = str(vo, "version_number");
                    if (vn == null || vn.isEmpty()) {
                        continue;
                    }
                    if (date != null && (best == null || date.isAfter(best))) {
                        best = date;
                        latestVer = vn;
                        latestId = str(vo, "id");
                        latestDate = str(vo, "date_published");
                    }
                }
            }
            if (latestVer == null) {
                latestVer = str(ver, "version_number");
                latestId = str(ver, "id");
                latestDate = str(ver, "date_published");
            }
            r.latestVersion = latestVer == null ? "" : latestVer;
            r.url = "https://modrinth.com/project/" + slug + (latestId == null ? "" : "/version/" + latestId);
            r.updateAvailable = !r.latestVersion.isEmpty() && !r.latestVersion.equalsIgnoreCase(r.version);
            if (r.version.isEmpty()) {
                r.error = "无法读取当前版本号";
            }
        } catch (Throwable e) {
            r.error = "查询失败: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        return r;
    }

    private static Instant parseInstant(String s) {
        if (s == null) {
            return null;
        }
        try {
            return Instant.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static String str(JsonObject o, String key) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) {
            return null;
        }
        JsonElement el = o.get(key);
        return el.isJsonPrimitive() ? el.getAsString() : null;
    }

    private static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(4000);
        c.setReadTimeout(6000);
        c.setRequestMethod("GET");
        c.setRequestProperty("User-Agent", "kxcs-service/0.3.10 (Minecraft server mod update checker)");
        c.setRequestProperty("Accept", "application/json");
        try {
            int code = c.getResponseCode();
            if (code == 404) {
                return null;
            }
            if (code < 200 || code >= 300) {
                throw new IOException("Modrinth 返回 HTTP " + code);
            }
            try (InputStream in = c.getInputStream()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    public static String sha1(Path file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        byte[] buf = new byte[65536];
        try (InputStream in = Files.newInputStream(file)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }
}
