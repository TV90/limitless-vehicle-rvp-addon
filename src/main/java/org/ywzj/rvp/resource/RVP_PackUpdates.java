package org.ywzj.rvp.resource;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.function.Function;

/** full 版同版本补丁检查。历史版本可以有多个合法摘要，但每个路径只对应一个随包文件。 */
final class RVP_PackUpdates {
    // 单个已迁走的历史资源不应中断后续补丁。
    private static final Logger LOGGER = LogUtils.getLogger();

    /** path 是包内相对路径，previousSha256 为空的记录只允许补缺。 */
    record Entry(String path, String previousSha256) {}

    private RVP_PackUpdates() {}

    static boolean apply(Path target, Entry[] updates, Function<String, InputStream> open)
            throws IOException, NoSuchAlgorithmException {
        Path root = target.toAbsolutePath().normalize();
        var candidates = new LinkedHashMap<String, Set<String>>();
        for (Entry update : updates) {
            Path file = root.resolve(update.path()).normalize();
            if (!file.startsWith(root) || file.equals(root)) {
                throw new IOException("Invalid bundled pack update path: " + update.path());
            }
            Set<String> hashes = candidates.computeIfAbsent(update.path(), ignored -> new HashSet<>());
            if (update.previousSha256() != null) hashes.add(update.previousSha256());
        }

        boolean changed = false;
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (var entry : candidates.entrySet()) {
            String path = entry.getKey();
            Path file = root.resolve(path).normalize();
            try {
                String original = null;
                if (Files.exists(file)) {
                    if (entry.getValue().isEmpty() || !Files.isRegularFile(file)) continue;
                    // 不按时间戳信任用户文件，只为命中候选的路径流式计算一次摘要。
                    original = hash(file, digest);
                    if (!entry.getValue().contains(original)) continue;
                }
                try (InputStream payload = open.apply(path)) {
                    if (payload == null) {
                        LOGGER.warn("Missing bundled RVP update, skipping {}", path);
                        continue;
                    }
                    if (install(file, original, payload, digest)) {
                        changed = true;
                        LOGGER.info("Applied RVP pack update {}", path);
                    }
                }
            } catch (IOException failure) {
                LOGGER.warn("Failed to update bundled RVP file {}", path, failure);
            }
        }
        return changed;
    }

    private static String hash(Path file, MessageDigest digest) throws IOException {
        digest.reset();
        try (var stream = new DigestInputStream(Files.newInputStream(file), digest)) {
            stream.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static boolean install(Path file, String original, InputStream payload, MessageDigest digest)
            throws IOException {
        Files.createDirectories(file.getParent());
        if (original == null) {
            try {
                Files.copy(payload, file);
                return true;
            } catch (FileAlreadyExistsException ignored) {
                return false;
            }
        }

        // 旧摘要与发行内容可能相同，此时不写临时文件，也不触发本体二次扫描。
        byte[] data = payload.readAllBytes();
        if (original.equals(HexFormat.of().formatHex(digest.digest(data)))) return false;
        Path staged = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
        try {
            Files.write(staged, data);
            // 仅在实际替换前复核，避免覆盖检查期间的用户修改。
            if (!original.equals(hash(file, digest))) return false;
            Files.move(staged, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } finally {
            Files.deleteIfExists(staged);
        }
    }
}
