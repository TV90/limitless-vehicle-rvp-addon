package org.ywzj.rvp.countermeasure;

import com.google.gson.Gson;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 验证炮塔朝向、齐射数量与展开计时。 */
class RVP_SmokeFanTest {
    @Test
    void fanFollowsTurretAndRemainingRounds() {
        var smoke = new Gson().fromJson("""
                {"fan_angle":120,"launch_pitch":10,"explode_tick":5,"grow_tick":45,
                 "radius":10,"interference_radius":20}
                """, RVP_CountermeasureSmokeData.class);
        // 取四个炮塔朝向，检查每发在本地水平面的角度和仰角。
        for (Vec3 forward : new Vec3[]{new Vec3(0, 0, 1), new Vec3(1, 0, 0),
                new Vec3(0, 0, -1), new Vec3(-1, 0, 0)}) {
            Vec3 right = new Vec3(-forward.z, 0, forward.x);
            for (int count : new int[]{1, 2, 4}) {
                for (int i = 0; i < count; i++) {
                    // 调用正式发射计算，单发居中，双发覆盖两端。
                    Vec3 dir = smoke.launchDirection(forward, i, count);
                    double expected = count == 1 ? 0 : -60 + i * (count == 2 ? 120 : 40);
                    assertEquals(expected, Math.toDegrees(Math.atan2(dir.dot(right), dir.dot(forward))), 0.01);
                    assertEquals(Math.sin(Math.toRadians(10)), dir.y, 1e-6);
                    assertEquals(1, dir.length(), 0.0001);
                }
            }
        }
        // 读取配置，确认提前起爆不改变完全展开时刻。
        assertEquals(50, smoke.getExplodeTick() + smoke.getGrowTick());
        assertEquals(20, smoke.getInterferenceRadius());
    }

    @Test
    void omittedSettingsKeepOriginalTimingAndRadius() {
        var smoke = new Gson().fromJson("{\"radius\":7}", RVP_CountermeasureSmokeData.class);
        // 不配置独立范围时两层等大，缺省仍在第 50 tick 完全展开。
        assertEquals(7, smoke.getInterferenceRadius());
        assertEquals(50, smoke.getExplodeTick() + smoke.getGrowTick());
    }
}
