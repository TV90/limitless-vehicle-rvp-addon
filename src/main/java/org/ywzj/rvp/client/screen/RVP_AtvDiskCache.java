package org.ywzj.rvp.client.screen;

import com.mojang.logging.LogUtils;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.CRC32;

/** 单线程串行读写定长 RGBA，磁盘线程只接触路径、标识和像素，不访问游戏状态。 */
final class RVP_AtvDiskCache {
    /** 版本包含快照尺寸与视角；修改生成方式时递增。 */
    private static final String FORMAT = "v1-192x112";
    /** 整张图固定长度，不接受文件提供的尺寸，不解码外部图片。 */
    static final int BYTES = 192 * 112 * 4;
    /** 同一进程串行执行，保证快速重进时上一次已提交的写入先完成。 */
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(task -> {
        var thread = new Thread(task, "RVP-ATV-cache");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    /** 路径只含本地目录和十六进制摘要，资源名不直接作为路径。 */
    private final Path directory;
    /** 只在后台线程计算一次资源指纹，读取失败时本次会话退回内存缓存。 */
    private final CompletableFuture<byte[]> stamp;

    RVP_AtvDiskCache(Path game, String packs) {
        directory = game.resolve("cache/ywzj_rvp/atv");
        stamp = CompletableFuture.supplyAsync(() -> {
            try {
                return fingerprint(game, packs);
            } catch (IOException | RuntimeException ex) {
                LogUtils.getLogger().debug("ATV cache fingerprint unavailable", ex);
                return null;
            }
        }, IO);
    }

    private static byte[] digest(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /** 资源包次序和本地包的路径、大小、修改时间共同参与校验，不扫描模型内容。 */
    private static byte[] fingerprint(Path game, String packs) throws IOException {
        var files = new ArrayList<String>();
        for (var root : List.of("limitless_vehicle", "resourcepacks", "mods")) {
            Path folder = game.resolve(root);
            if (!Files.isDirectory(folder)) continue;
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (attrs.isRegularFile() && (name.endsWith(".json") || name.endsWith(".png")
                            || name.endsWith(".zip") || name.endsWith(".jar") || name.endsWith(".js")
                            || name.endsWith(".mcmeta") || name.endsWith(".obj"))) {
                        files.add(game.relativize(file) + "|" + attrs.size() + "|" + attrs.lastModifiedTime());
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        Collections.sort(files);
        return digest(FORMAT + "\n" + packs + "\n" + String.join("\n", files));
    }

    private Path path(String key) {
        return directory.resolve(HexFormat.of().formatHex(digest(key)) + ".rgba");
    }

    CompletableFuture<byte[]> read(String key) {
        return stamp.thenApplyAsync(version -> {
            if (version == null) return null;
            Path file = path(key);
            try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
                if (!Arrays.equals(version, in.readNBytes(version.length))) return null;
                int checksum = in.readInt();
                byte[] pixels = in.readNBytes(BYTES);
                if (pixels.length != BYTES || in.read() != -1) return null;
                var crc = new CRC32();
                crc.update(pixels);
                return checksum == (int)crc.getValue() ? pixels : null;
            } catch (IOException | RuntimeException missing) {
                return null;
            }
        }, IO);
    }

    /** 临时文件与最终文件同目录，截断或损坏的条目按未命中处理。 */
    CompletableFuture<Void> write(String key, byte[] pixels) {
        if (pixels.length != BYTES) throw new IllegalArgumentException("Unexpected snapshot size");
        return stamp.thenAcceptAsync(version -> {
            if (version == null) return;
            try {
                Files.createDirectories(directory);
                Path target = path(key);
                Path temp = target.resolveSibling(target.getFileName() + ".part");
                var crc = new CRC32();
                crc.update(pixels);
                try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                    out.write(version);
                    out.writeInt((int)crc.getValue());
                    out.write(pixels);
                }
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException ex) {
                LogUtils.getLogger().debug("ATV cache write skipped", ex);
            }
        }, IO);
    }
}
