package com.yanchi.playerlatency.security;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.yanchi.playerlatency.core.Platform;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 全局操作审计日志：追加写入 config/.kxcs-audit/audit.jsonl，内存保留最近若干条供页面检索。
 */
public final class AuditLog {
    public static final class Entry {
        public String time;
        public String actor;
        public String category;
        public String action;
        public String target;
        public String detail;

        public Entry() {
        }

        public Entry(String time, String actor, String category, String action, String target, String detail) {
            this.time = time;
            this.actor = actor;
            this.category = category;
            this.action = action;
            this.target = target;
            this.detail = detail;
        }
    }

    private static final int MAX_MEMORY = 2000;
    private static final long MAX_FILE_BYTES = 4L * 1024 * 1024;
    private final Path dir;
    private final Path file;
    private final Platform platform;
    private final Gson gson = new GsonBuilder().disableHtmlEscaping().create();
    private final Object lock = new Object();
    private final ArrayDeque<Entry> entries = new ArrayDeque<>();

    public AuditLog(Platform platform) {
        this.platform = platform;
        this.dir = platform.configDir().resolve(".kxcs-audit");
        this.file = dir.resolve("audit.jsonl");
        load();
    }

    private void load() {
        synchronized (lock) {
            entries.clear();
            if (!Files.exists(file)) {
                return;
            }
            try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.isBlank()) {
                        continue;
                    }
                    try {
                        Entry e = gson.fromJson(line, Entry.class);
                        if (e != null) {
                            entries.addLast(e);
                        }
                    } catch (Exception ignored) {
                    }
                }
                while (entries.size() > MAX_MEMORY) {
                    entries.removeFirst();
                }
            } catch (Exception e) {
                platform.warn("读取审计日志失败: " + e.getMessage());
            }
        }
    }

    public void record(String actor, String category, String action, String target, String detail) {
        Entry e = new Entry(OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                actor == null ? "system" : actor,
                category == null ? "其他" : category,
                action == null ? "" : action,
                target == null ? "" : target,
                detail == null ? "" : detail);
        synchronized (lock) {
            entries.addLast(e);
            while (entries.size() > MAX_MEMORY) {
                entries.removeFirst();
            }
            try {
                Files.createDirectories(dir);
                if (Files.exists(file) && Files.size(file) > MAX_FILE_BYTES) {
                    Path old = dir.resolve("audit.old.jsonl");
                    try {
                        Files.move(file, old, StandardCopyOption.REPLACE_EXISTING);
                    } catch (Exception ignored) {
                        Files.deleteIfExists(file);
                    }
                }
                try (BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                    w.write(gson.toJson(e));
                    w.write("\n");
                }
            } catch (Exception ex) {
                platform.warn("写入审计日志失败: " + ex.getMessage());
            }
        }
    }

    /** 按时间倒序返回匹配的日志；q 同时匹配操作、目标与详情 */
    public List<Entry> query(String q, String category, int offset, int limit) {
        String keyword = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        String cat = category == null ? "" : category.trim();
        int skip = Math.max(0, offset);
        int max = Math.max(1, Math.min(limit, 500));
        List<Entry> out = new ArrayList<>();
        synchronized (lock) {
            int index = entries.size() - 1;
            List<Entry> snapshot = new ArrayList<>(entries);
            for (int i = snapshot.size() - 1; i >= 0; i--) {
                Entry e = snapshot.get(i);
                if (!cat.isEmpty() && !cat.equals(e.category)) {
                    continue;
                }
                if (!keyword.isEmpty()) {
                    String hay = ((e.action == null ? "" : e.action) + " "
                            + (e.target == null ? "" : e.target) + " "
                            + (e.detail == null ? "" : e.detail) + " "
                            + (e.actor == null ? "" : e.actor) + " "
                            + (e.category == null ? "" : e.category)).toLowerCase(Locale.ROOT);
                    if (!hay.contains(keyword)) {
                        continue;
                    }
                }
                if (index >= skip) {
                    out.add(e);
                }
                index--;
                if (out.size() >= max) {
                    break;
                }
            }
        }
        return out;
    }

    public int count(String q, String category) {
        String keyword = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        String cat = category == null ? "" : category.trim();
        int n = 0;
        synchronized (lock) {
            for (Entry e : entries) {
                if (!cat.isEmpty() && !cat.equals(e.category)) {
                    continue;
                }
                if (!keyword.isEmpty()) {
                    String hay = ((e.action == null ? "" : e.action) + " "
                            + (e.target == null ? "" : e.target) + " "
                            + (e.detail == null ? "" : e.detail) + " "
                            + (e.actor == null ? "" : e.actor) + " "
                            + (e.category == null ? "" : e.category)).toLowerCase(Locale.ROOT);
                    if (!hay.contains(keyword)) {
                        continue;
                    }
                }
                n++;
            }
        }
        return n;
    }
}
