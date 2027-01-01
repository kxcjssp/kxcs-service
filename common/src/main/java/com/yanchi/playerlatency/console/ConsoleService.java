package com.yanchi.playerlatency.console;

import com.yanchi.playerlatency.config.ConfigManager;
import com.yanchi.playerlatency.core.Platform;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 网页服务端终端后端：采集 logs/latest.log 增量日志（环形缓冲），并把网页命令提交到服务端主线程执行。
 */
public final class ConsoleService {
    public record LogLine(long seq, String text) {
    }

    public record ExecResult(boolean ok, String message) {
    }

    private static final int MAX_LINES = 2000;
    private static final int INITIAL_TAIL_BYTES = 64 * 1024;
    private static final int MAX_LINE_CHARS = 4000;
    private static final long MIN_EXEC_INTERVAL_MS = 100L;
    private static final long EXEC_TIMEOUT_MS = 8000L;

    private final Platform platform;
    private final ConfigManager configs;
    private final Path logFile;
    private final Object lock = new Object();
    private final ArrayDeque<LogLine> lines = new ArrayDeque<>();
    private final ByteArrayOutputStream lineBuf = new ByteArrayOutputStream();

    private ScheduledExecutorService executor;
    private long nextSeq = 1;
    private long filePos;
    private Object fileKey;
    private boolean initialized;
    private long lastExecAt;
    private volatile boolean running;

    public ConsoleService(Platform platform, ConfigManager configs) {
        this.platform = platform;
        this.configs = configs;
        this.logFile = platform.logFile();
    }

    public void start() {
        if (running) {
            return;
        }
        running = true;
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "KXCs-service-console");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(() -> {
            try {
                poll();
            } catch (Throwable ignored) {
            }
        }, 0L, 250L, TimeUnit.MILLISECONDS);
    }

    public void stop() {
        running = false;
        if (executor != null) {
            try {
                executor.shutdownNow();
            } catch (Throwable ignored) {
            }
            executor = null;
        }
    }

    public List<LogLine> allLines() {
        synchronized (lock) {
            return new ArrayList<>(lines);
        }
    }

    public long latestSeq() {
        synchronized (lock) {
            return nextSeq - 1;
        }
    }

    /**
     * @param since 上次收到的最大序号；<=0 表示首次加载，返回最近 limit 行
     */
    public List<LogLine> logsSince(long since, int limit) {
        int max = Math.max(1, Math.min(limit, 500));
        synchronized (lock) {
            List<LogLine> out = new ArrayList<>();
            if (since <= 0) {
                int total = lines.size();
                int skip = Math.max(0, total - max);
                int i = 0;
                for (LogLine l : lines) {
                    if (i++ >= skip) {
                        out.add(l);
                    }
                }
                return out;
            }
            for (LogLine l : lines) {
                if (l.seq > since) {
                    out.add(l);
                    if (out.size() >= max) {
                        break;
                    }
                }
            }
            return out;
        }
    }

    /**
     * 在服务端主线程执行命令并等待结束。
     */
    public ExecResult execute(String raw) {
        if (!configs.isConsoleEnabled()) {
            return new ExecResult(false, "网页终端未启用（consoleEnabled=false）");
        }
        String cmd = raw == null ? "" : raw.trim();
        while (cmd.startsWith("/")) {
            cmd = cmd.substring(1).trim();
        }
        if (cmd.isEmpty()) {
            throw new IllegalArgumentException("命令不能为空");
        }
        if (cmd.length() > 2000) {
            throw new IllegalArgumentException("命令过长（最多 2000 个字符）");
        }
        if (cmd.indexOf('\n') >= 0 || cmd.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("一次只能执行一条命令");
        }
        long now = System.currentTimeMillis();
        synchronized (lock) {
            if (now - lastExecAt < MIN_EXEC_INTERVAL_MS) {
                return new ExecResult(false, "命令发送过于频繁，请稍后再试");
            }
            lastExecAt = now;
        }
        platform.info("[网页终端] " + cmd);
        CompletableFuture<Boolean> future;
        try {
            future = platform.executeServerCommand(cmd);
        } catch (Throwable t) {
            return new ExecResult(false, "提交命令失败: " + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : ": " + t.getMessage()));
        }
        try {
            future.get(EXEC_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return new ExecResult(true, "命令已提交（等待响应超时）");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return new ExecResult(false, "命令执行出错: " + cause.getClass().getSimpleName()
                    + (cause.getMessage() == null ? "" : ": " + cause.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ExecResult(false, "命令等待被中断");
        }
        try {
            poll();
        } catch (Throwable ignored) {
        }
        return new ExecResult(true, "已执行");
    }

    // ---------------- 日志文件增量采集 ----------------

    private void poll() {
        synchronized (lock) {
            if (!Files.exists(logFile)) {
                return;
            }
            BasicFileAttributes attr;
            try {
                attr = Files.readAttributes(logFile, BasicFileAttributes.class);
            } catch (IOException e) {
                return;
            }
            Object key = attr.fileKey();
            long size = attr.size();
            if (!initialized) {
                fileKey = key;
                loadInitialTail(size);
                return;
            }
            if ((key != null && fileKey != null && !key.equals(fileKey)) || size < filePos) {
                // 日志轮转或截断：从头读取新文件
                fileKey = key;
                filePos = 0;
                lineBuf.reset();
            }
            if (size <= filePos) {
                return;
            }
            try (SeekableByteChannel ch = Files.newByteChannel(logFile, StandardOpenOption.READ)) {
                ch.position(filePos);
                ByteBuffer buf = ByteBuffer.allocate(64 * 1024);
                while (true) {
                    int n = ch.read(buf);
                    if (n <= 0) {
                        break;
                    }
                    filePos += n;
                    byte[] chunk = new byte[n];
                    buf.flip();
                    buf.get(chunk);
                    buf.clear();
                    appendBytes(chunk, 0, n);
                }
            } catch (IOException ignored) {
            }
        }
    }

    private void loadInitialTail(long size) {
        lineBuf.reset();
        long start = Math.max(0L, size - INITIAL_TAIL_BYTES);
        try (SeekableByteChannel ch = Files.newByteChannel(logFile, StandardOpenOption.READ)) {
            ch.position(start);
            ByteBuffer buf = ByteBuffer.allocate((int) Math.min(size - start, INITIAL_TAIL_BYTES));
            while (buf.hasRemaining()) {
                int n = ch.read(buf);
                if (n <= 0) {
                    break;
                }
            }
            buf.flip();
            byte[] data = new byte[buf.remaining()];
            buf.get(data);
            int offset = 0;
            if (start > 0) {
                int nl = -1;
                for (int i = 0; i < data.length; i++) {
                    if (data[i] == '\n') {
                        nl = i;
                        break;
                    }
                }
                offset = nl >= 0 ? nl + 1 : data.length;
            }
            appendBytes(data, offset, data.length - offset);
        } catch (IOException ignored) {
        }
        filePos = size;
        initialized = true;
    }

    private void appendBytes(byte[] data, int off, int len) {
        for (int i = off; i < off + len; i++) {
            byte b = data[i];
            if (b == '\n') {
                String line = new String(lineBuf.toByteArray(), StandardCharsets.UTF_8);
                lineBuf.reset();
                if (line.endsWith("\r")) {
                    line = line.substring(0, line.length() - 1);
                }
                addLine(line);
            } else {
                lineBuf.write(b);
            }
        }
    }

    private void addLine(String raw) {
        String line = raw == null ? "" : raw.replaceAll("\\x1B\\[[0-9;?]*[ -/]*[@-~]", "");
        if (line.length() > MAX_LINE_CHARS) {
            line = line.substring(0, MAX_LINE_CHARS) + "…";
        }
        lines.addLast(new LogLine(nextSeq++, line));
        while (lines.size() > MAX_LINES) {
            lines.removeFirst();
        }
    }
}
