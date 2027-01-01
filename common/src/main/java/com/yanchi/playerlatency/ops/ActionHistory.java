package com.yanchi.playerlatency.ops;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.yanchi.playerlatency.core.Platform;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 玩家操作历史：内存 + config/.kxcs-action-history.json 持久化，保留最近 200 条。
 */
public final class ActionHistory {
    public static final class Entry {
        public String id;
        public String time;
        public String actor;
        public String action;
        public String target;
        public String command;
        /** 可撤销时记录的反向命令（白名单内） */
        public String undoCommand;
        public boolean undone;
    }

    private static final int MAX = 200;
    private final Path file;
    private final Platform platform;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private final Deque<Entry> entries = new ArrayDeque<>();

    public ActionHistory(Platform platform) {
        this.platform = platform;
        this.file = platform.configDir().resolve(".kxcs-action-history.json");
        load();
    }

    private void load() {
        synchronized (entries) {
            entries.clear();
            if (!Files.exists(file)) {
                return;
            }
            try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                List<Entry> list = gson.fromJson(r, new TypeToken<List<Entry>>() { }.getType());
                if (list != null) {
                    for (Entry e : list) {
                        if (e != null) {
                            entries.addLast(e);
                        }
                    }
                }
                while (entries.size() > MAX) {
                    entries.removeFirst();
                }
            } catch (Exception e) {
                platform.warn("读取操作历史失败: " + e.getMessage());
            }
        }
    }

    public void record(String actor, String action, String target, String command) {
        record(actor, action, target, command, null);
    }

    public void record(String actor, String action, String target, String command, String undoCommand) {
        Entry e = new Entry();
        e.id = Long.toString(System.currentTimeMillis(), 36) + "-" + Long.toString(System.nanoTime() & 0xffffff, 36);
        e.time = OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        e.actor = actor == null ? "system" : actor;
        e.action = action == null ? "" : action;
        e.target = target == null ? "" : target;
        e.command = command == null ? "" : command;
        e.undoCommand = undoCommand == null || undoCommand.isBlank() ? null : undoCommand;
        synchronized (entries) {
            entries.addLast(e);
            while (entries.size() > MAX) {
                entries.removeFirst();
            }
            save();
        }
    }

    /** 按 id 查找记录副本 */
    public Entry find(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        synchronized (entries) {
            for (Entry e : entries) {
                if (id.equals(e.id)) {
                    Entry c = new Entry();
                    c.id = e.id;
                    c.time = e.time;
                    c.actor = e.actor;
                    c.action = e.action;
                    c.target = e.target;
                    c.command = e.command;
                    c.undoCommand = e.undoCommand;
                    c.undone = e.undone;
                    return c;
                }
            }
        }
        return null;
    }

    public void markUndone(String id) {
        synchronized (entries) {
            for (Entry e : entries) {
                if (id != null && id.equals(e.id)) {
                    e.undone = true;
                    save();
                    return;
                }
            }
        }
    }

    public List<Entry> list() {
        List<Entry> out;
        synchronized (entries) {
            out = new ArrayList<>(entries);
        }
        java.util.Collections.reverse(out);
        return out;
    }

    public void clear() {
        synchronized (entries) {
            entries.clear();
            save();
        }
    }

    private void save() {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            List<Entry> list = new ArrayList<>(entries);
            try (BufferedWriter w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                gson.toJson(list, w);
            }
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception atomicFailed) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            platform.warn("保存操作历史失败: " + e.getMessage());
        }
    }
}
