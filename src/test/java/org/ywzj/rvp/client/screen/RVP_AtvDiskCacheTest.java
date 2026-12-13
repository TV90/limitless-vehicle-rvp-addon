package org.ywzj.rvp.client.screen;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class RVP_AtvDiskCacheTest {
    @TempDir Path game;

    @Test void newSessionReusesPixelsAndSeparatesKinds() {
        var cache = new RVP_AtvDiskCache(game, "base");
        byte[] pixels = new byte[RVP_AtvDiskCache.BYTES];
        Arrays.fill(pixels, (byte)123);
        pixels[0] = 1;
        pixels[pixels.length - 1] = 42;
        cache.write("vehicle/test:name", pixels).join();
        var reopened = new RVP_AtvDiskCache(game, "base");
        assertArrayEquals(pixels, reopened.read("vehicle/test:name").join());
        assertNull(reopened.read("mob/test:name").join());
        assertNull(new RVP_AtvDiskCache(game, "other").read("vehicle/test:name").join());
    }

    @Test void packChangeInvalidatesOldImage() throws Exception {
        Path model = Files.createDirectories(game.resolve("limitless_vehicle/demo")).resolve("model.json");
        Files.writeString(model, "old");
        var cache = new RVP_AtvDiskCache(game, "base");
        cache.write("id", new byte[RVP_AtvDiskCache.BYTES]).join();
        Files.writeString(model, "updated");
        assertNull(new RVP_AtvDiskCache(game, "base").read("id").join());
    }

    @Test void corruptTruncatedAndOversizedEntriesFallBack() throws Exception {
        var cache = new RVP_AtvDiskCache(game, "");
        String key = "vehicle/../../bad";
        byte[] pixels = new byte[RVP_AtvDiskCache.BYTES];
        cache.write(key, pixels).join();
        Path file;
        try (var files = Files.list(game.resolve("cache/ywzj_rvp/atv"))) {
            file = files.findFirst().orElseThrow();
        }
        byte[] data = Files.readAllBytes(file);
        data[data.length - 1] ^= 42;
        Files.write(file, data);
        assertNull(cache.read(key).join());
        Files.write(file, new byte[3]);
        assertNull(cache.read(key).join());
        cache.write(key, pixels).join();
        Files.write(file, new byte[1], StandardOpenOption.APPEND);
        assertNull(cache.read(key).join());
        assertThrows(IllegalArgumentException.class, () -> cache.write(key, new byte[2]));
    }

    @Test void diskHitsBypassModelDelay() {
        var queue = new RVP_AtvPreviewQueue<Integer>();
        queue.reset(0);
        queue.add(1);
        queue.add(2);
        assertEquals(2, queue.takeCached(value -> value == 2));
        assertNull(queue.takeCached(value -> value == 2));
        assertNull(queue.poll(10, 1));
        assertEquals(1, queue.takeCached(value -> true));
    }
}
