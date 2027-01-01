package org.ywzj.rvp.client.particle;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.client.particle.RVP_ParticleLight.*;

/** 用合成坐标验证同一次绘制的键、冲突替换及失效，不依赖车型或世界。 */
class RVP_ParticleLightTest {
    @Test
    void zeroLightAndOriginAreValidUntilNextPass() {
        Table table = new Table();
        // 空表、合法的全暗光照和下一次绘制必须能区分。
        int slot = Table.index(0, 0, 0);
        table.clear();
        assertEquals(ORIGINAL, table.read(slot, 0, 0, 0));
        table.write(slot, 0, 0, 0, 0);
        assertEquals(0, table.read(slot, 0, 0, 0));
        table.clear();
        assertEquals(ORIGINAL, table.read(slot, 0, 0, 0));
    }

    @Test
    void sameBucketNeverAliasesAnyAxis() {
        Table table = new Table();
        // 强制同槽，在三轴上分别引入差异，旧坐标只能未命中。
        int slot = Table.index(-4, 13, -8);
        table.write(slot, -4, 13, -8, 0xF00040);
        assertEquals(ORIGINAL, table.read(slot, 4, 13, -8));
        assertEquals(ORIGINAL, table.read(slot, -4, 14, -8));
        assertEquals(ORIGINAL, table.read(slot, -4, 13, 8));
        table.write(slot, -4, 14, -8, 0x400020);
        assertEquals(ORIGINAL, table.read(slot, -4, 13, -8));
        assertEquals(0x400020, table.read(slot, -4, 14, -8));
    }

    @Test
    void repeatedQueriesMatchReferenceIncludingCollisions() {
        record Cell(int x, int y, int z) {}
        var random = new Random(61);
        var reference = new HashMap<Cell, Integer>();
        var table = new Table();
        // 混入大量负坐标和覆盖写。命中时必须等于无容量限制的参考表。
        for (int pass = 0; pass < 4; pass++) {
            table.clear();
            reference.clear();
            for (int n = 0; n < 16384; n++) {
                int x = random.nextInt(-16, 16), y = random.nextInt(-2, 3), z = random.nextInt(-16, 16);
                var key = new Cell(x, y, z);
                int slot = Table.index(x, y, z);
                int actual = table.read(slot, x, y, z);
                if (actual != ORIGINAL) assertEquals(reference.get(key), Integer.valueOf(actual));
                int packed = random.nextInt(16) << 20 | random.nextInt(16) << 4;
                table.write(slot, x, y, z, packed);
                reference.put(key, packed);
                assertEquals(packed, table.read(slot, x, y, z));
            }
        }
    }

    @Test
    void onlySynchronousDustScopeIsEligible() throws InterruptedException {
        // 模拟嵌套发射，同线程范围外和其他线程均不得标记普通碎屑。
        assertFalse(vehicleDust());
        beginDust();
        try {
            beginDust();
            endDust();
            assertTrue(vehicleDust());
            boolean[] observed = {true};
            Thread other = new Thread(() -> observed[0] = vehicleDust());
            other.start();
            other.join();
            assertFalse(observed[0]);
        } finally {
            endDust();
        }
        assertFalse(vehicleDust());
    }
}
