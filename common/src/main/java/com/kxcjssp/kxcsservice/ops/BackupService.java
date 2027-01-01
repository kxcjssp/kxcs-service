package com.kxcjssp.kxcsservice.ops;

import com.kxcjssp.kxcsservice.core.Platform;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 备份管理：读取 config/.kxcs-backups 中由本模组生成的 server.properties 与模组配置备份，
 * 支持列表、与当前文件对比以及回滚（回滚前会再次备份当前文件）。
 */
public final class BackupService {
    public record BackupEntry(String name, String kind, String target, long size, long modifiedAt) {
    }

    public record DiffLine(String type, String text) {
    }

    public record DiffResult(String name, String target, boolean targetExists, int added, int removed,
                             boolean truncated, List<DiffLine> lines) {
    }

    private static final int MAX_DIFF_LINES = 1500;
    private final Platform platform;
    private final Path gameDir;
    private final Path configDir;
    private final Path backupsDir;

    public BackupService(Platform platform) {
        this.platform = platform;
        this.configDir = platform.configDir();
        Path parent = configDir == null ? null : configDir.toAbsolutePath().getParent();
        this.gameDir = parent == null ? configDir : parent;
        this.backupsDir = configDir == null ? gameDir.resolve(".kxcs-backups") : configDir.resolve(".kxcs-backups");
    }

    public Path backupsDir() {
        return backupsDir;
    }

    public List<BackupEntry> list() {
        List<BackupEntry> out = new ArrayList<>();
        if (backupsDir == null || !Files.isDirectory(backupsDir)) {
            return out;
        }
        try (Stream<Path> stream = Files.list(backupsDir)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".bak"))
                    .forEach(p -> {
                        String name = p.getFileName().toString();
                        String kind = name.startsWith("server.properties.") ? "server" : "config";
                        String target = targetOf(name);
                        if (target == null) {
                            return;
                        }
                        try {
                            long ts = timestampOf(name);
                            out.add(new BackupEntry(name, kind, target, Files.size(p),
                                    ts > 0L ? ts : Files.getLastModifiedTime(p).toMillis()));
                        } catch (IOException ignored) {
                        }
                    });
        } catch (IOException ignored) {
        }
        out.sort(Comparator.comparingLong(BackupEntry::modifiedAt).reversed()
                .thenComparing(Comparator.comparing(BackupEntry::name).reversed()));
        return out;
    }

    public BackupEntry find(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        for (BackupEntry e : list()) {
            if (e.name().equals(name)) {
                return e;
            }
        }
        return null;
    }

    /** 从备份文件名解析创建时间戳（name.<millis>.bak），Windows 上文件复制会继承源文件修改时间 */
    private static long timestampOf(String name) {
        if (name == null || !name.endsWith(".bak")) {
            return 0L;
        }
        String stem = name.substring(0, name.length() - 4);
        int dot = stem.lastIndexOf('.');
        if (dot <= 0) {
            return 0L;
        }
        String ts = stem.substring(dot + 1);
        if (!ts.matches("\\d{1,19}")) {
            return 0L;
        }
        try {
            return Long.parseLong(ts);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** 根据备份文件名推断对应的当前文件（相对游戏根目录） */
    private static String targetOf(String backupName) {
        if (backupName == null || backupName.contains("/") || backupName.contains("\\") || backupName.contains("..")) {
            return null;
        }
        if (backupName.startsWith("server.properties.")) {
            return "server.properties";
        }
        if (!backupName.endsWith(".bak")) {
            return null;
        }
        String stem = backupName.substring(0, backupName.length() - 4);
        int dot = stem.lastIndexOf('.');
        if (dot <= 0) {
            return null;
        }
        String ts = stem.substring(dot + 1);
        if (!ts.matches("\\d+")) {
            return null;
        }
        String file = stem.substring(0, dot);
        if (file.isBlank() || file.contains("/") || file.contains("\\")) {
            return null;
        }
        return "config/" + file;
    }

    private Path resolveTarget(BackupEntry entry) {
        String rel = entry.target();
        if ("server.properties".equals(rel)) {
            return gameDir.resolve("server.properties").normalize();
        }
        String file = rel.substring("config/".length());
        Path target = configDir.resolve(file).normalize();
        if (!target.startsWith(configDir.normalize()) || !configDir.normalize().equals(target.getParent())) {
            throw new IllegalArgumentException("备份目标不合法: " + rel);
        }
        return target;
    }

    public DiffResult diff(String name) throws IOException {
        BackupEntry entry = find(name);
        if (entry == null) {
            throw new IllegalArgumentException("备份不存在: " + name);
        }
        List<String> oldLines = Files.readAllLines(backupsDir.resolve(entry.name()), StandardCharsets.UTF_8);
        Path target = resolveTarget(entry);
        boolean exists = Files.exists(target);
        List<String> newLines = exists ? Files.readAllLines(target, StandardCharsets.UTF_8) : List.of();
        return buildDiff(entry.name(), entry.target(), exists, oldLines, newLines);
    }

    private static DiffResult buildDiff(String name, String target, boolean targetExists,
                                        List<String> oldLines, List<String> newLines) {
        List<DiffLine> out = new ArrayList<>();
        int added = 0;
        int removed = 0;
        boolean truncated = false;
        if (oldLines.size() <= 700 && newLines.size() <= 700) {
            int n = oldLines.size();
            int m = newLines.size();
            int[][] lcs = new int[n + 1][m + 1];
            for (int i = n - 1; i >= 0; i--) {
                for (int j = m - 1; j >= 0; j--) {
                    lcs[i][j] = oldLines.get(i).equals(newLines.get(j))
                            ? lcs[i + 1][j + 1] + 1
                            : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
                }
            }
            int i = 0;
            int j = 0;
            while (i < n || j < m) {
                if (i < n && j < m && oldLines.get(i).equals(newLines.get(j))) {
                    if (out.size() < MAX_DIFF_LINES) {
                        out.add(new DiffLine("same", oldLines.get(i)));
                    } else {
                        truncated = true;
                    }
                    i++;
                    j++;
                } else if (j < m && (i >= n || lcs[i][j + 1] >= lcs[i + 1][j])) {
                    added++;
                    if (out.size() < MAX_DIFF_LINES) {
                        out.add(new DiffLine("add", newLines.get(j)));
                    } else {
                        truncated = true;
                    }
                    j++;
                } else {
                    removed++;
                    if (out.size() < MAX_DIFF_LINES) {
                        out.add(new DiffLine("del", oldLines.get(i)));
                    } else {
                        truncated = true;
                    }
                    i++;
                }
            }
        } else {
            int max = Math.max(oldLines.size(), newLines.size());
            for (int i = 0; i < max; i++) {
                String a = i < oldLines.size() ? oldLines.get(i) : null;
                String b = i < newLines.size() ? newLines.get(i) : null;
                if (a != null && a.equals(b)) {
                    if (out.size() < MAX_DIFF_LINES) {
                        out.add(new DiffLine("same", a));
                    } else {
                        truncated = true;
                    }
                } else {
                    if (a != null) {
                        removed++;
                        if (out.size() < MAX_DIFF_LINES) {
                            out.add(new DiffLine("del", a));
                        } else {
                            truncated = true;
                        }
                    }
                    if (b != null) {
                        added++;
                        if (out.size() < MAX_DIFF_LINES) {
                            out.add(new DiffLine("add", b));
                        } else {
                            truncated = true;
                        }
                    }
                }
            }
        }
        return new DiffResult(name, target, targetExists, added, removed, truncated, out);
    }

    public String restore(String name) throws IOException {
        BackupEntry entry = find(name);
        if (entry == null) {
            throw new IllegalArgumentException("备份不存在: " + name);
        }
        Path backup = backupsDir.resolve(entry.name());
        Path target = resolveTarget(entry);
        long now = System.currentTimeMillis();
        if (Files.exists(target)) {
            Files.createDirectories(backupsDir);
            String prefix = "server.properties".equals(entry.target())
                    ? "server.properties." : target.getFileName() + ".";
            Path safety = backupsDir.resolve(prefix + now + ".bak");
            while (safety.getFileName().toString().equals(entry.name())) {
                now++;
                safety = backupsDir.resolve(prefix + now + ".bak");
            }
            Files.copy(target, safety, StandardCopyOption.REPLACE_EXISTING);
        }
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".restore.tmp");
        Files.copy(backup, tmp, StandardCopyOption.REPLACE_EXISTING);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception atomicFailed) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return "已恢复 " + entry.target() + "（来源备份: " + entry.name() + "），原文件已另行备份。"
                + ("server.properties".equals(entry.target()) ? " server.properties 修改需重启服务端后生效。" : "");
    }
}
