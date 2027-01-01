package com.yanchi.playerlatency.ops;

import com.yanchi.playerlatency.core.Platform;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 世界目录自动备份：将存档目录打包为 zip 存放到 游戏根目录/backups/kxcs-world/，按保留数量清理旧备份。
 */
public final class WorldBackupService {
    public record WorldBackup(String name, long size, long modifiedAt) {
    }

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private final Platform platform;
    private final Path gameDir;
    private final Path backupDir;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "kxcs-world-backup");
        t.setDaemon(true);
        return t;
    });

    public WorldBackupService(Platform platform) {
        this.platform = platform;
        Path cfg = platform.configDir();
        Path parent = cfg == null ? null : cfg.toAbsolutePath().getParent();
        this.gameDir = parent == null ? Paths.get(".").toAbsolutePath() : parent;
        this.backupDir = gameDir.resolve("backups").resolve("kxcs-world");
    }

    public Path backupDir() {
        return backupDir;
    }

    public boolean isRunning() {
        return running.get();
    }

    /** 读取 server.properties 的 level-name 得到世界目录（默认 world） */
    public Path worldDir() {
        String level = "world";
        try {
            Path props = gameDir.resolve("server.properties");
            if (Files.isRegularFile(props)) {
                for (String line : Files.readAllLines(props, StandardCharsets.UTF_8)) {
                    String t = line.trim();
                    if (t.startsWith("level-name=")) {
                        String v = t.substring("level-name=".length()).trim();
                        if (!v.isEmpty() && v.matches("[A-Za-z0-9_\\-]{1,64}")) {
                            level = v;
                        }
                        break;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return gameDir.resolve(level).normalize();
    }

    public List<WorldBackup> list() {
        List<WorldBackup> out = new ArrayList<>();
        if (!Files.isDirectory(backupDir)) {
            return out;
        }
        try (Stream<Path> stream = Files.list(backupDir)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                    .forEach(p -> {
                        try {
                            out.add(new WorldBackup(p.getFileName().toString(), Files.size(p),
                                    Files.getLastModifiedTime(p).toMillis()));
                        } catch (IOException ignored) {
                        }
                    });
        } catch (IOException ignored) {
        }
        out.sort(Comparator.comparingLong(WorldBackup::modifiedAt).reversed());
        return out;
    }

    public void backupAsync(int keep, Consumer<String> onDone) {
        if (!running.compareAndSet(false, true)) {
            if (onDone != null) {
                onDone.accept("已有世界备份正在进行，请稍候");
            }
            return;
        }
        executor.submit(() -> {
            String msg;
            try {
                WorldBackup b = doBackup(keep);
                msg = "已完成世界备份: " + b.name() + "（" + (b.size() / 1024 / 1024) + " MB）";
                platform.info("[世界备份] " + msg);
            } catch (Throwable e) {
                msg = "世界备份失败: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                platform.warn("[世界备份] " + msg);
            } finally {
                running.set(false);
            }
            if (onDone != null) {
                onDone.accept(msg);
            }
        });
    }

    /** 同步执行备份（仅由后台线程或测试调用） */
    public WorldBackup doBackup(int keep) throws IOException {
        Path world = worldDir();
        if (!Files.isDirectory(world)) {
            throw new IOException("未找到世界目录: " + world.getFileName());
        }
        Files.createDirectories(backupDir);
        String base = "world-" + LocalDateTime.now().format(TS);
        String name = base + ".zip";
        int n = 2;
        while (Files.exists(backupDir.resolve(name))) {
            name = base + "-" + (n++) + ".zip";
        }
        Path tmp = backupDir.resolve("." + name + ".tmp");
        Path target = backupDir.resolve(name);
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(world)) {
            walk.filter(Files::isRegularFile).forEach(files::add);
        }
        files.sort(Comparator.comparing(p -> world.relativize(p).toString().replace('\\', '/')));
        List<String> skipped = new ArrayList<>();
        try {
            writeZip(world, files, tmp, skipped);
        } catch (IOException e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
            }
            throw e;
        }
        try {
            Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
        if (!skipped.isEmpty()) {
            platform.warn("[世界备份] 已跳过被占用或锁定的文件 " + skipped.size() + " 个: " + skipped);
        }
        prune(keep);
        return new WorldBackup(name, Files.size(target), Files.getLastModifiedTime(target).toMillis());
    }

    private void writeZip(Path world, List<Path> files, Path tmp, List<String> skipped) throws IOException {
        try (OutputStream fos = new BufferedOutputStream(Files.newOutputStream(tmp), 65536);
             ZipOutputStream zos = new ZipOutputStream(fos, StandardCharsets.UTF_8)) {
            byte[] buf = new byte[65536];
            for (Path file : files) {
                String rel = world.relativize(file).toString().replace('\\', '/');
                // Windows 下运行中的服务端会独占 session.lock，跳过锁文件与其他被占用的文件
                if (rel.endsWith("session.lock") || rel.endsWith(".lock")) {
                    skipped.add(rel);
                    continue;
                }
                InputStream raw;
                try {
                    raw = new BufferedInputStream(Files.newInputStream(file), 65536);
                } catch (IOException locked) {
                    skipped.add(rel);
                    continue;
                }
                try (InputStream in = raw) {
                    ZipEntry entry = new ZipEntry(rel);
                    try {
                        entry.setTime(Files.getLastModifiedTime(file).toMillis());
                    } catch (IOException ignored) {
                    }
                    zos.putNextEntry(entry);
                    int r;
                    while ((r = in.read(buf)) > 0) {
                        zos.write(buf, 0, r);
                    }
                    zos.closeEntry();
                }
            }
        }
    }

    private void prune(int keep) {
        int max = Math.max(1, Math.min(keep, 50));
        List<WorldBackup> all = list();
        for (int i = max; i < all.size(); i++) {
            try {
                Files.deleteIfExists(backupDir.resolve(all.get(i).name()));
            } catch (IOException ignored) {
            }
        }
    }

    public boolean delete(String name) throws IOException {
        if (name == null || !name.matches("world-[A-Za-z0-9_-]+\\.zip")) {
            throw new IOException("备份文件名不合法");
        }
        Path p = backupDir.resolve(name).normalize();
        if (!p.getParent().equals(backupDir.normalize())) {
            throw new IOException("备份文件名不合法");
        }
        return Files.deleteIfExists(p);
    }

    public void shutdown() {
        executor.shutdownNow();
    }
}
