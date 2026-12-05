package org.ywzj.rvp.countermeasure;

import com.google.gson.Gson;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationLevel;
import org.ywzj.rvp.weapon.data.RVP_DetonateData;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_DetonationSmokeTest {
    @BeforeAll
    static void initialize() {
        // 调用已有仿真初始化，烟幕数据反序列化不依赖其他测试先启动注册表。
        RVP_ProjectileSimulationBootstrap.initialize();
    }

    @Test
    void configuredCloudObscuresAnInfraredRayAtFullSizeFromSpawn() {
        var config = new Gson().fromJson("{\"smoke_screen_data\": {}}", RVP_DetonateData.class).getSmokeScreenData();
        assertTrue(config.isActive());
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var center = new Vec3(0, 12, 10);
        // 调用正式烟幕工厂和反制查询，确认刚生成的体积就参与制导遮挡。
        var smoke = RVP_SmokeEntity.createDetonationCloud(level, center, config.getSize(), config.getLifetimeTick());
        level.addObserver(smoke);
        assertTrue(smoke.isExploded());
        assertEquals(80, smoke.getLifetimeTick());
        assertEquals(center, smoke.getBoundingBox().getCenter());
        assertEquals(5.0, smoke.getBoundingBox().getXsize());
        assertEquals(5.0, smoke.getBoundingBox().getYsize());
        assertEquals(5.0, smoke.getBoundingBox().getZsize());

        var seeker = new Marker(EntityType.MARKER, level);
        seeker.setPos(0, 12, 0);
        var target = new Marker(EntityType.MARKER, level);
        target.setPos(0, 12, 20);
        assertFalse(RVP_CountermeasureState.isOpticalTargetVisible(seeker, target));
        target.setPos(9, 12, 20);
        assertTrue(RVP_CountermeasureState.isOpticalTargetVisible(seeker, target));
    }

    @Test
    void omittedOrDisabledCloudDoesNotOptIn() {
        var gson = new Gson();
        assertNull(gson.fromJson("{}", RVP_DetonateData.class).getSmokeScreenData());
        var disabled = gson.fromJson("""
                {"smoke_screen_data": {"size": 5, "lifetime_tick": 0}}
                """, RVP_DetonateData.class);
        assertFalse(disabled.getSmokeScreenData().isActive());
    }
}
