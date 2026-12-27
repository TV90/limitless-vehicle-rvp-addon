package org.ywzj.rvp.resource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class RVP_PackUpdatesTest {
    // 独立测试包，绝不改动玩家目录。
    @TempDir Path root;

    @Test void oncePerPathAndIdempotent() throws Exception {
        Path file = Files.writeString(root.resolve("demo.json"), "old");
        var entries = new RVP_PackUpdates.Entry[]{
                new RVP_PackUpdates.Entry("removed.json", null),
                new RVP_PackUpdates.Entry("demo.json", hash("other")),
                new RVP_PackUpdates.Entry("demo.json", hash("old")),
                new RVP_PackUpdates.Entry("demo.json", hash("new"))};
        AtomicInteger opens = new AtomicInteger();
        for (boolean changed : new boolean[]{true, false}) {
            assertEquals(changed, RVP_PackUpdates.apply(root, entries, path -> {
                if (path.equals("removed.json")) return null;
                opens.incrementAndGet();
                return new ByteArrayInputStream("new".getBytes(UTF_8));
            }));
        }
        assertEquals(2, opens.get());
        assertEquals("new", Files.readString(file));
        Files.writeString(file, "custom");
        assertFalse(RVP_PackUpdates.apply(root, entries, path -> {
            assertEquals("removed.json", path);
            return null;
        }));
        assertEquals("custom", Files.readString(file));
    }

    @Test void missingOnlyAndPathGuard() throws Exception {
        var entries = new RVP_PackUpdates.Entry[]{new RVP_PackUpdates.Entry("assets/file", null)};
        assertTrue(RVP_PackUpdates.apply(root, entries, path -> new ByteArrayInputStream(new byte[]{1})));
        assertFalse(RVP_PackUpdates.apply(root, entries, path -> fail("不应打开已有文件的补缺资源")));
        var invalid = new RVP_PackUpdates.Entry[]{new RVP_PackUpdates.Entry("../outside", null)};
        assertThrows(IOException.class, () -> RVP_PackUpdates.apply(root, invalid, path -> fail()));
    }

    private static String hash(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(UTF_8)));
    }
}
