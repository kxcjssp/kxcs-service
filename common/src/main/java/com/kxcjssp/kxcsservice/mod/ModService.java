package com.kxcjssp.kxcsservice.mod;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.kxcjssp.kxcsservice.platform.EntrySupport;
import com.kxcjssp.kxcsservice.config.ConfigManager;
import com.kxcjssp.kxcsservice.core.Platform;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 服务端模组管理：扫描 mods/ 与 mods-disabled/，启停、删除、上传，以及实验性的模组配置编辑。
 * Minecraft 不支持运行时热加载/卸载模组，文件变更在下次重启后生效。
 */
public final class ModService {
    public static final int MAX_UPLOAD_BYTES = 32 * 1024 * 1024;
    public static final int MAX_CONFIG_BYTES = 512 * 1024;
    private static final String SELF_MOD_ID = "kxcjsspmcservice";
    private static final String LEGACY_SELF_MOD_ID = "playerlatency";
    private static final Set<String> CONFIG_EXTS = Set.of(
            "json", "toml", "properties", "cfg", "conf", "yml", "yaml", "txt", "ini", "snbt", "hocon");

    public record ModEntry(String file, boolean enabled, boolean loaded, boolean pendingRestart, boolean self,
                           String modId, String name, String version, String authors, String description,
                           long size, long modifiedAt, List<String> dependencies, List<String> missingDeps) {
    }

    public record ConfigFileEntry(String path, long size, long modifiedAt) {
    }

    static final class Meta {
        final String id;
        final String name;
        final String version;
        final String authors;
        final String description;

        Meta(String id, String name, String version, String authors, String description) {
            this.id = id;
            this.name = name;
            this.version = version;
            this.authors = authors;
            this.description = description;
        }
    }

    private static final class LoadedSnapshot {
        final Set<String> ids = new HashSet<>();
        final Set<String> fileNames = new HashSet<>();
    }

    private final Platform platform;
    private final ConfigManager configs;
    private final Path configDir;
    private final Path modsDir;
    private final Path disabledDir;
    private final Path backupsDir;
    private final Set<String> pendingFiles = ConcurrentHashMap.newKeySet();
    private final Set<String> pendingDeletes = ConcurrentHashMap.newKeySet();

    public ModService(Platform platform, ConfigManager configs) {
        this.platform = platform;
        this.configs = configs;
        this.configDir = platform.configDir();
        Path gameDir = configDir == null ? Paths.get(".") : configDir.getParent();
        if (gameDir == null) {
            gameDir = configDir;
        }
        this.modsDir = gameDir.resolve("mods");
        this.disabledDir = gameDir.resolve("mods-disabled");
        this.backupsDir = configDir == null ? Paths.get("config", ".kxcs-backups") : configDir.resolve(".kxcs-backups");
    }

    public Path modsDir() {
        return modsDir;
    }

    public int pendingRestartCount() {
        return pendingFiles.size() + pendingDeletes.size();
    }

    public Path disabledDir() {
        return disabledDir;
    }

    /** 检查已安装模组（按模组 ID 去重，跳过本模组）的 Modrinth 更新 */
    public List<UpdateChecker.Result> checkUpdates() {
        List<Path> jars = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ModEntry e : listMods()) {
            if (e.self() || e.modId() == null || e.modId().isEmpty()) {
                continue;
            }
            Path p = (e.enabled() ? modsDir : disabledDir).resolve(e.file());
            if (Files.isRegularFile(p) && seen.add(e.modId())) {
                jars.add(p);
            }
        }
        return UpdateChecker.check(jars);
    }

    /** 已启用模组的全部模组 ID（用于依赖检测） */
    private Set<String> enabledModIds() {
        Set<String> ids = new HashSet<>();
        ids.add("minecraft");
        ids.add("java");
        ids.add("fabricloader");
        ids.add("forge");
        ids.add("neoforge");
        ids.add("fml");
        if (modsDir != null && Files.isDirectory(modsDir)) {
            try (Stream<Path> stream = Files.list(modsDir)) {
                stream.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                        .forEach(p -> {
                            String id = readMeta(p).id;
                            if (id != null && !id.isEmpty()) {
                                ids.add(id);
                            }
                        });
            } catch (IOException ignored) {
            }
        }
        return ids;
    }

    public List<ModEntry> listMods() {
        LoadedSnapshot loaded = loadLoadedSnapshot();
        Set<String> enabledIds = enabledModIds();
        List<ModEntry> out = new ArrayList<>();
        scanDir(modsDir, true, loaded, enabledIds, out);
        scanDir(disabledDir, false, loaded, enabledIds, out);
        out.sort(Comparator.comparing((ModEntry e) -> !e.enabled)
                .thenComparing(e -> (e.name == null || e.name.isEmpty() ? e.file : e.name).toLowerCase(Locale.ROOT)));
        return out;
    }

    private void scanDir(Path dir, boolean enabled, LoadedSnapshot loaded, Set<String> enabledIds, List<ModEntry> out) {
        if (dir == null || !Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .forEach(p -> {
                        String fn = p.getFileName().toString();
                        String fnLower = fn.toLowerCase(Locale.ROOT);
                        Meta meta = readMeta(p);
                        boolean isLoaded = isLoadedJar(loaded, fnLower, meta.id);
                        boolean self = isSelfModId(meta.id) || looksLikeSelfName(fnLower);
                        long size = 0L;
                        long modified = 0L;
                        try {
                            size = Files.size(p);
                            modified = Files.getLastModifiedTime(p).toMillis();
                        } catch (IOException ignored) {
                        }
                        List<String> deps = readDependencies(p, meta.id);
                        List<String> missing = new ArrayList<>();
                        if (enabled) {
                            for (String dep : deps) {
                                if (!enabledIds.contains(dep)) {
                                    missing.add(dep);
                                }
                            }
                        }
                        out.add(new ModEntry(fn, enabled, isLoaded, pendingFiles.contains(fnLower), self,
                                meta.id == null ? "" : meta.id,
                                meta.name == null ? fn : meta.name,
                                meta.version == null ? "" : meta.version,
                                meta.authors == null ? "" : meta.authors,
                                meta.description == null ? "" : meta.description,
                                size, modified, deps, missing));
                    });
        } catch (IOException ignored) {
        }
    }

    public String toggle(String file, boolean enable) throws IOException {
        String name = validJarName(file);
        Path src = (enable ? disabledDir : modsDir).resolve(name);
        Path dst = (enable ? modsDir : disabledDir).resolve(name);
        if (!Files.isRegularFile(src)) {
            throw new IOException((enable ? "已禁用目录" : "mods 目录") + "中找不到模组: " + name);
        }
        if (Files.exists(dst)) {
            throw new IOException("目标位置已存在同名文件: " + name);
        }
        if (isSelfJar(src)) {
            throw new IOException("不能禁用或启用 KXC's service 自身");
        }
        Files.createDirectories(dst.getParent());
        try {
            moveFile(src, dst);
        } catch (IOException e) {
            throw new IOException("无法移动模组文件（可能正被服务端占用）：" + name
                    + "。Windows 下正在运行的模组 jar 会被锁定，需停止服务端后手动移动", e);
        }
        pendingFiles.add(name.toLowerCase(Locale.ROOT));
        platform.info("[模组管理] 已" + (enable ? "启用" : "禁用") + "模组: " + name + "（重启后生效）");
        return "已" + (enable ? "启用" : "禁用") + " " + name + "，重启服务端后生效";
    }

    public String delete(String file) throws IOException {
        String name = validJarName(file);
        Path inMods = modsDir.resolve(name);
        Path inDisabled = disabledDir.resolve(name);
        Path target = Files.isRegularFile(inMods) ? inMods : (Files.isRegularFile(inDisabled) ? inDisabled : null);
        if (target == null) {
            throw new IOException("找不到模组文件: " + name);
        }
        if (isSelfJar(target)) {
            throw new IOException("不能删除 KXC's service 自身");
        }
        LoadedSnapshot loaded = loadLoadedSnapshot();
        String key = name.toLowerCase(Locale.ROOT);
        boolean wasLoaded = isLoadedJar(loaded, key, readMeta(target).id);
        try {
            Files.delete(target);
        } catch (IOException e) {
            throw new IOException("无法删除模组文件（可能正被服务端占用）：" + name
                    + "。Windows 下正在运行的模组 jar 会被锁定，需停止服务端后手动删除", e);
        }
        pendingFiles.remove(key);
        if (wasLoaded) {
            pendingDeletes.add(key);
        }
        platform.info("[模组管理] 已删除模组: " + name + (wasLoaded ? "（重启后生效）" : ""));
        return "已删除 " + name + (wasLoaded ? "，重启服务端后生效" : "");
    }

    public String upload(String rawName, byte[] data) throws IOException {
        String name = validJarName(rawName);
        if (data == null || data.length == 0) {
            throw new IOException("上传内容为空");
        }
        if (data.length > MAX_UPLOAD_BYTES) {
            throw new IOException("文件过大（最大 " + (MAX_UPLOAD_BYTES / 1024 / 1024) + " MB）");
        }
        if (data.length < 4 || data[0] != 'P' || data[1] != 'K') {
            throw new IOException("不是有效的 jar/zip 文件");
        }
        if (Files.exists(modsDir.resolve(name)) || Files.exists(disabledDir.resolve(name))) {
            throw new IOException("已存在同名模组: " + name);
        }
        Files.createDirectories(modsDir);
        Path tmp = modsDir.resolve(".upload-" + UUID.randomUUID() + ".tmp");
        try {
            Files.write(tmp, data);
            try (ZipFile zf = new ZipFile(tmp.toFile())) {
                boolean hasMeta = zf.getEntry("fabric.mod.json") != null
                        || zf.getEntry("META-INF/mods.toml") != null
                        || zf.getEntry("META-INF/neoforge.mods.toml") != null;
                if (!hasMeta) {
                    throw new IOException("jar 中未找到 fabric.mod.json / mods.toml 模组元数据");
                }
            }
            moveFile(tmp, modsDir.resolve(name));
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
            }
        }
        pendingFiles.add(name.toLowerCase(Locale.ROOT));
        platform.info("[模组管理] 已上传模组: " + name + "（" + data.length + " 字节，重启后生效）");
        return "已上传 " + name + "，重启服务端后生效";
    }

    // ---------------- 模组配置（实验性功能） ----------------

    public List<ConfigFileEntry> listConfigFiles() {
        List<ConfigFileEntry> out = new ArrayList<>();
        if (configDir == null || !Files.isDirectory(configDir)) {
            return out;
        }
        try (Stream<Path> stream = Files.walk(configDir, 4)) {
            stream.filter(Files::isRegularFile).forEach(p -> {
                Path rel = configDir.relativize(p);
                String relStr = rel.toString().replace('\\', '/');
                String[] parts = relStr.split("/");
                for (String part : parts) {
                    if (part.isEmpty() || part.startsWith(".")) {
                        return;
                    }
                }
                String fn = p.getFileName().toString();
                if (!isConfigAllowed(fn)) {
                    return;
                }
                try {
                    long size = Files.size(p);
                    if (size > MAX_CONFIG_BYTES) {
                        return;
                    }
                    Path real = p.toRealPath();
                    if (!real.startsWith(configDir.toRealPath())) {
                        return;
                    }
                    out.add(new ConfigFileEntry(relStr, size, Files.getLastModifiedTime(p).toMillis()));
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
        out.sort(Comparator.comparing(ConfigFileEntry::path));
        return out;
    }

    public String readConfigFile(String rel) throws IOException {
        Path p = resolveConfigFile(rel);
        if (!Files.isRegularFile(p)) {
            throw new IOException("配置文件不存在: " + rel);
        }
        if (Files.size(p) > MAX_CONFIG_BYTES) {
            throw new IOException("配置文件过大（最大 512 KB）");
        }
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    public String writeConfigFile(String rel, String content) throws IOException {
        if (!configs.isExperimentalEnabled()) {
            throw new IOException("实验性功能未开启，请先在「本模组设置」页面开启「实验性功能」开关");
        }
        Path p = resolveConfigFile(rel);
        if (!Files.isRegularFile(p)) {
            throw new IOException("配置文件不存在: " + rel);
        }
        if (content == null) {
            throw new IOException("缺少文件内容");
        }
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_CONFIG_BYTES) {
            throw new IOException("配置文件内容过大（最大 512 KB）");
        }
        Files.createDirectories(backupsDir);
        String fn = p.getFileName().toString();
        String backupName = fn + "." + System.currentTimeMillis() + ".bak";
        Path backup = backupsDir.resolve(backupName);
        Files.copy(p, backup);
        Path tmp = p.resolveSibling("." + fn + ".kxcs.tmp");
        try {
            Files.write(tmp, bytes);
            try {
                Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception atomicFailed) {
                Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
            }
        }
        platform.info("[模组配置] 已保存 " + rel.replace('\\', '/') + "（备份: " + backupName + "）");
        return "已保存配置 " + rel.replace('\\', '/') + "，通常需要重启对应模组或服务端后生效（旧文件已备份）";
    }

    private Path resolveConfigFile(String rel) throws IOException {
        if (rel == null) {
            throw new IOException("缺少配置文件路径");
        }
        String clean = rel.trim().replace('\\', '/');
        while (clean.startsWith("./")) {
            clean = clean.substring(2);
        }
        if (clean.isEmpty() || clean.startsWith("/") || clean.indexOf(':') >= 0) {
            throw new IOException("配置文件路径不合法");
        }
        for (String part : clean.split("/")) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.startsWith(".")) {
                throw new IOException("配置文件路径不合法");
            }
        }
        String fn = clean.substring(clean.lastIndexOf('/') + 1);
        if (!isConfigAllowed(fn)) {
            throw new IOException("不支持编辑该类型的配置文件: " + fn);
        }
        Path root = configDir.toAbsolutePath().normalize();
        Path p = root.resolve(clean).normalize();
        if (!p.startsWith(root)) {
            throw new IOException("配置文件路径不合法");
        }
        if (Files.exists(p)) {
            Path realRoot = root.toRealPath();
            Path real = p.toRealPath();
            if (!real.startsWith(realRoot)) {
                throw new IOException("配置文件路径不合法");
            }
            return real;
        }
        return p;
    }

    private static boolean isConfigAllowed(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.equals("player-latency.json") || lower.equals("player-latency-permissions.json")
                || lower.startsWith("player-latency.json.") || lower.startsWith("player-latency-permissions.json.")) {
            return false;
        }
        int dot = lower.lastIndexOf('.');
        if (dot < 0 || dot == lower.length() - 1) {
            return false;
        }
        return CONFIG_EXTS.contains(lower.substring(dot + 1));
    }

    // ---------------- 元数据与加载器信息 ----------------

    private static boolean isLoadedJar(LoadedSnapshot loaded, String fnLower, String modId) {
        return loaded.fileNames.contains(fnLower)
                || (loaded.fileNames.isEmpty() && modId != null && loaded.ids.contains(modId));
    }

    private static boolean isSelfModId(String id) {
        return SELF_MOD_ID.equals(id) || LEGACY_SELF_MOD_ID.equals(id);
    }

    private static boolean looksLikeSelfName(String fnLower) {
        return fnLower.contains("kxcs-service") || fnLower.contains("kxcs_service")
                || fnLower.contains("player-latency") || fnLower.contains("playerlatency");
    }

    private static boolean isSelfJar(Path jar) {
        if (looksLikeSelfName(jar.getFileName().toString().toLowerCase(Locale.ROOT))) {
            return true;
        }
        return isSelfModId(readMeta(jar).id);
    }

    /** 读取模组 jar 声明的必需前置依赖 ID 列表（按当前加载器只读取对应元数据，避免 universal jar 混读其它加载器依赖） */
    static List<String> readDependencies(Path jar, String selfId) {
        List<String> out = new ArrayList<>();
        Set<String> ignored = new HashSet<>(Set.of("minecraft", "java", "fabricloader", "forge", "neoforge", "fml"));
        if (selfId != null && !selfId.isEmpty()) {
            ignored.add(selfId.toLowerCase(Locale.ROOT));
        }
        String loader = EntrySupport.currentLoader();
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            ZipEntry fabric = zf.getEntry("fabric.mod.json");
            ZipEntry neo = zf.getEntry("META-INF/neoforge.mods.toml");
            ZipEntry forge = zf.getEntry("META-INF/mods.toml");
            try {
                if ("fabric".equals(loader)) {
                    if (fabric != null) {
                        parseFabricDeps(readEntry(zf, fabric), ignored, out);
                    } else if (forge != null) {
                        parseTomlDeps(readEntry(zf, forge), ignored, out);
                    } else if (neo != null) {
                        parseTomlDeps(readEntry(zf, neo), ignored, out);
                    }
                } else if ("neoforge".equals(loader)) {
                    ZipEntry t = neo != null ? neo : forge;
                    if (t != null) {
                        parseTomlDeps(readEntry(zf, t), ignored, out);
                    } else if (fabric != null) {
                        parseFabricDeps(readEntry(zf, fabric), ignored, out);
                    }
                } else {
                    if (forge != null) {
                        parseTomlDeps(readEntry(zf, forge), ignored, out);
                    } else if (neo != null) {
                        parseTomlDeps(readEntry(zf, neo), ignored, out);
                    } else if (fabric != null) {
                        parseFabricDeps(readEntry(zf, fabric), ignored, out);
                    }
                }
            } catch (Throwable ignoredErr) {
            }
        } catch (Throwable ignoredErr) {
        }
        return out;
    }

    private static void parseFabricDeps(String text, Set<String> ignored, List<String> out) {
        try {
            JsonElement el = JsonParser.parseString(text);
            if (el.isJsonObject()) {
                JsonObject o = el.getAsJsonObject();
                if (o.has("depends") && o.get("depends").isJsonObject()) {
                    for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("depends").entrySet()) {
                        String id = e.getKey() == null ? "" : e.getKey().trim().toLowerCase(Locale.ROOT);
                        if (!id.isEmpty() && !ignored.contains(id) && !out.contains(id)) {
                            out.add(id);
                        }
                    }
                }
            }
        } catch (Throwable ignoredErr) {
        }
    }

    private static void parseTomlDeps(String text, Set<String> ignored, List<String> out) {
        String depId = null;
        boolean required = false;
        String section = "";
        for (String rawLine : text.split("\\R", -1)) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("[[")) {
                if (depId != null && required) {
                    addDep(out, ignored, depId);
                }
                depId = null;
                required = false;
                String inner = line.substring(2);
                int close = inner.indexOf("]]");
                if (close >= 0) {
                    inner = inner.substring(0, close).trim();
                }
                section = inner.toLowerCase(Locale.ROOT);
                continue;
            }
            if (line.startsWith("[")) {
                if (depId != null && required) {
                    addDep(out, ignored, depId);
                }
                depId = null;
                required = false;
                section = "";
                continue;
            }
            if (!section.startsWith("dependencies.")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            String val = parseTomlScalar(line.substring(eq + 1).trim());
            if (key.equals("modId")) {
                depId = val.toLowerCase(Locale.ROOT);
            } else if (key.equals("mandatory") && "true".equalsIgnoreCase(val)) {
                required = true;
            } else if (key.equals("type") && "required".equalsIgnoreCase(val)) {
                required = true;
            }
        }
        if (depId != null && required) {
            addDep(out, ignored, depId);
        }
    }

    private static void addDep(List<String> out, Set<String> ignored, String depId) {
        if (depId != null && !depId.isEmpty() && !ignored.contains(depId) && !out.contains(depId)) {
            out.add(depId);
        }
    }

    static Meta readMeta(Path jar) {
        String fallbackName = jar.getFileName().toString();
        if (fallbackName.toLowerCase(Locale.ROOT).endsWith(".jar")) {
            fallbackName = fallbackName.substring(0, fallbackName.length() - 4);
        }
        String loader = EntrySupport.currentLoader();
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            ZipEntry fabric = zf.getEntry("fabric.mod.json");
            ZipEntry neo = zf.getEntry("META-INF/neoforge.mods.toml");
            ZipEntry forge = zf.getEntry("META-INF/mods.toml");
            String[] order;
            if ("fabric".equals(loader)) {
                order = new String[]{"fabric.mod.json", "META-INF/mods.toml", "META-INF/neoforge.mods.toml"};
            } else if ("neoforge".equals(loader)) {
                order = new String[]{"META-INF/neoforge.mods.toml", "META-INF/mods.toml", "fabric.mod.json"};
            } else {
                order = new String[]{"META-INF/mods.toml", "META-INF/neoforge.mods.toml", "fabric.mod.json"};
            }
            for (String name : order) {
                ZipEntry entry;
                if ("fabric.mod.json".equals(name)) {
                    entry = fabric;
                } else if ("META-INF/neoforge.mods.toml".equals(name)) {
                    entry = neo;
                } else {
                    entry = forge;
                }
                if (entry == null) {
                    continue;
                }
                Meta m = "fabric.mod.json".equals(name)
                        ? parseFabricJson(readEntry(zf, entry))
                        : parseToml(readEntry(zf, entry));
                if (m.id != null || m.name != null) {
                    return m;
                }
            }
        } catch (Throwable ignored) {
        }
        return new Meta(null, fallbackName, null, null, null);
    }

    private static String readEntry(ZipFile zf, ZipEntry entry) throws IOException {
        try (InputStream in = zf.getInputStream(entry)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0 && total < 1024 * 1024) {
                out.write(buf, 0, n);
                total += n;
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    private static Meta parseFabricJson(String text) {
        try {
            JsonElement el = JsonParser.parseString(text);
            if (!el.isJsonObject()) {
                return new Meta(null, null, null, null, null);
            }
            JsonObject o = el.getAsJsonObject();
            String id = jsonString(o, "id");
            String name = jsonString(o, "name");
            String version = jsonString(o, "version");
            String desc = jsonString(o, "description");
            String authors = "";
            if (o.has("authors") && o.get("authors").isJsonArray()) {
                List<String> list = new ArrayList<>();
                for (JsonElement a : o.getAsJsonArray("authors")) {
                    if (a.isJsonPrimitive()) {
                        list.add(a.getAsString());
                    } else if (a.isJsonObject()) {
                        String an = jsonString(a.getAsJsonObject(), "name");
                        if (an != null) {
                            list.add(an);
                        }
                    }
                }
                authors = String.join(", ", list);
            }
            return new Meta(limit(id, 120), limit(name == null || name.isBlank() ? id : name, 160),
                    limit(version, 80), limit(authors, 200), limit(desc, 600));
        } catch (Throwable ignored) {
            return new Meta(null, null, null, null, null);
        }
    }

    private static String jsonString(JsonObject o, String key) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) {
            return null;
        }
        JsonElement el = o.get(key);
        if (el.isJsonPrimitive()) {
            return el.getAsString();
        }
        return null;
    }

    private static Meta parseToml(String text) {
        String id = null;
        String name = null;
        String version = null;
        String authors = null;
        String desc = null;
        String[] lines = text.split("\\R", -1);
        boolean inMods = false;
        boolean seenMods = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.startsWith("[[mods]]")) {
                if (seenMods) {
                    break;
                }
                seenMods = true;
                inMods = true;
                continue;
            }
            if (line.startsWith("[")) {
                inMods = false;
                continue;
            }
            if (!inMods || line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            String val = line.substring(eq + 1).trim();
            String triple = val.startsWith("\"\"\"") ? "\"\"\"" : (val.startsWith("'''") ? "'''" : null);
            if (triple != null) {
                StringBuilder acc = new StringBuilder(val.substring(3));
                while (acc.indexOf(triple) < 0 && i + 1 < lines.length) {
                    i++;
                    acc.append('\n').append(lines[i]);
                }
                int end = acc.indexOf(triple);
                if (end >= 0) {
                    acc.setLength(end);
                }
                val = acc.toString().trim();
            } else {
                val = parseTomlScalar(val);
            }
            switch (key) {
                case "modId":
                    if (id == null) id = val;
                    break;
                case "displayName":
                    if (name == null) name = val;
                    break;
                case "version":
                    if (version == null) version = val;
                    break;
                case "authors":
                    if (authors == null) authors = val;
                    break;
                case "description":
                    if (desc == null) desc = val;
                    break;
                default:
                    break;
            }
        }
        return new Meta(limit(id, 120), limit(name == null || name.isBlank() ? id : name, 160),
                limit(version, 80), limit(authors, 200), limit(desc, 600));
    }

    private static String parseTomlScalar(String raw) {
        String s = raw.trim();
        if (s.startsWith("\"")) {
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '\\' && i + 1 < s.length()) {
                    char n = s.charAt(++i);
                    if (n == 'n') sb.append('\n');
                    else if (n == 't') sb.append('\t');
                    else sb.append(n);
                } else if (c == '"') {
                    break;
                } else {
                    sb.append(c);
                }
            }
            return sb.toString();
        }
        if (s.startsWith("'")) {
            int end = s.indexOf('\'', 1);
            return end > 0 ? s.substring(1, end) : s.substring(1);
        }
        int hash = s.indexOf('#');
        if (hash >= 0) {
            s = s.substring(0, hash).trim();
        }
        return s;
    }

    private static String limit(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) + "…" : t;
    }

    private LoadedSnapshot loadLoadedSnapshot() {
        LoadedSnapshot snap = new LoadedSnapshot();
        if (tryLoadFabric(snap) || tryLoadForgeLike(snap)) {
            return snap;
        }
        return snap;
    }

    private static boolean tryLoadFabric(LoadedSnapshot snap) {
        try {
            Class<?> loaderCls = Class.forName("net.fabricmc.loader.api.FabricLoader");
            Object loader = loaderCls.getMethod("getInstance").invoke(null);
            Object mods = call(loader, "getAllMods", "getMods");
            if (!(mods instanceof Collection<?> col)) {
                return false;
            }
            for (Object mod : col) {
                Object md = call(mod, "getMetadata");
                String id = asString(call(md, "getId"));
                if (id != null) {
                    snap.ids.add(id);
                }
                Object origin = call(mod, "getOrigin");
                Object paths = call(origin, "getPaths");
                if (paths instanceof Iterable<?> it) {
                    for (Object p : it) {
                        addFileName(snap, p);
                    }
                }
            }
            return !snap.ids.isEmpty() || !snap.fileNames.isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean tryLoadForgeLike(LoadedSnapshot snap) {
        for (String cn : new String[]{"net.minecraftforge.fml.ModList", "net.neoforged.fml.ModList"}) {
            try {
                Class<?> cls = Class.forName(cn);
                Object modList = cls.getMethod("get").invoke(null);
                Object mods = call(modList, "getMods");
                if (!(mods instanceof Collection<?> col)) {
                    continue;
                }
                for (Object mod : col) {
                    String id = asString(call(mod, "getModId"));
                    if (id != null) {
                        snap.ids.add(id);
                    }
                    Object owner = call(mod, "getOwningFile");
                    Object file = call(owner, "getFile");
                    Object path = file == null ? null : call(file, "getFilePath");
                    if (path == null) {
                        path = call(owner, "getFilePath");
                    }
                    addFileName(snap, path);
                }
                if (!snap.ids.isEmpty() || !snap.fileNames.isEmpty()) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static void addFileName(LoadedSnapshot snap, Object pathObj) {
        if (pathObj == null) {
            return;
        }
        try {
            Path p = pathObj instanceof Path pp ? pp : Paths.get(pathObj.toString());
            Path fileName = p.getFileName();
            if (fileName != null) {
                snap.fileNames.add(fileName.toString().toLowerCase(Locale.ROOT));
            }
        } catch (Throwable ignored) {
        }
    }

    private static Object call(Object target, String... names) {
        if (target == null) {
            return null;
        }
        for (String name : names) {
            try {
                Method m = target.getClass().getMethod(name);
                m.setAccessible(true);
                return m.invoke(target);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String asString(Object o) {
        return o == null ? null : o.toString();
    }

    private static String validJarName(String raw) throws IOException {
        if (raw == null) {
            throw new IOException("缺少模组文件名");
        }
        String name = raw.trim();
        if (name.isEmpty() || name.length() > 160 || !name.toLowerCase(Locale.ROOT).endsWith(".jar")
                || name.contains("/") || name.contains("\\") || name.contains("..")
                || !name.matches("[^\\\\/:*?\"<>|\\x00-\\x1F]+")) {
            throw new IOException("模组文件名不合法（仅支持直接位于模组目录下的 .jar 文件）");
        }
        return name;
    }

    private static void moveFile(Path src, Path dst) throws IOException {
        try {
            Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception atomicFailed) {
            Files.move(src, dst);
        }
    }
}
