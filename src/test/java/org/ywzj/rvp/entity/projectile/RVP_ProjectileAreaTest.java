package org.ywzj.rvp.entity.projectile;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.api.RVP_ProjectileAreaApi;
import org.ywzj.rvp.weapon.core.RVP_ProjectileEntityFactory;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;

import static org.junit.jupiter.api.Assertions.*;

/** 用真实注册的六类弹体验证服务端区域接入，无需加载游戏存档。 */
class RVP_ProjectileAreaTest {
    /** 加载 ServerLevel 类之前先注册原版和 RVP 的测试实体。 */
    @org.junit.jupiter.api.BeforeAll
    static void initialize() {
        RVP_ProjectileSimulationBootstrap.initialize();
    }

    private static RVP_ProjectileSimulationLevel world() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        // 测试环境未启动服务器线程，以测试线程模拟主线程身份。
        RVP_ProjectileSimulationBootstrap.write(MinecraftServer.class, level.getServer(), "serverThread", Thread.currentThread());
        return level;
    }

    @Test void areaRegistrationAndPathWindow() {
        var level = world();
        Vec3 velocity = new Vec3(7, 0, 0);
        RVP_ProjectileAreaApi.Provider area = (world, a, b) -> world != level || Math.max(a.x, b.x) <= 14;
        assertFalse(RVP_ProjectileAreaApi.hasProvider());
        assertEquals(4, RVP_ProjectileAreaPath.allowedTicks(level, Vec3.ZERO, velocity, 4));
        RVP_ProjectileAreaApi.registerProvider(area);
        try {
            assertThrows(IllegalStateException.class, () -> RVP_ProjectileAreaApi.registerProvider(area));
            assertFalse(RVP_ProjectileAreaApi.unregisterProvider((w, a, b) -> false));
            assertEquals(2, RVP_ProjectileAreaPath.allowedTicks(level, Vec3.ZERO, velocity, 4));
            assertEquals(0, RVP_ProjectileAreaPath.allowedTicks(level, velocity.scale(2), velocity, 4));
            assertTrue(RVP_ProjectileAreaApi.allows(level, velocity, velocity.scale(2)));
        } finally {
            assertTrue(RVP_ProjectileAreaApi.unregisterProvider(area));
        }
    }

    @Test void allKindsStopBeforeSpawnPreloadButRemotePolicyDoesNotExemptTerminal() {
        var level = world();
        RVP_ProjectileAreaApi.Provider area = (w, from, to) -> from.x >= 0 && to.x >= 0;
        RVP_ProjectileAreaApi.registerProvider(area);
        try {
            int checked = 0;
            for (var kind : RVP_EnumWeaponKind.values()) {
                var type = RVP_ProjectileEntityFactory.entityTypeFor(kind);
                if (type == null) continue;
                var data = new RVP_WeaponData();
                data.setWeaponKind(kind);
                data.setWeaponId(net.minecraft.resources.ResourceLocation.tryParse("rvp:area_test"));
                var projectile = RVP_ProjectileEntityFactory.create(kind, type, level, data);
                assertNotNull(projectile);
                projectile.setRemoteChunkPathEnabled(true);
                projectile.setPos(-10, 120, 0);
                projectile.primeDynamicChunkPath();
                assertTrue(projectile.isRemoved(), kind.name());
                assertFalse(RVP_ProjectileAreaApi.selfDestruct(projectile));
                checked++;
            }
            assertEquals(6, checked);
            assertFalse(RVP_ProjectileAreaApi.selfDestruct(new Marker(EntityType.MARKER, level)));
        } finally {
            RVP_ProjectileAreaApi.unregisterProvider(area);
        }
    }

    @Test void preservePodOriginThroughSaveAndVirtualFlight() {
        var level = world();
        var type = RVP_ProjectileEntityFactory.entityTypeFor(RVP_EnumWeaponKind.MISSILE);
        var pod = new RVP_MissileEntity(type, level);
        pod.markPodFireSupport();
        var loaded = new RVP_MissileEntity(type, level);
        loaded.load(pod.saveWithoutId(new CompoundTag()));
        assertTrue(loaded.isPodFireSupport());
        var restored = new RVP_MissileEntity(type, level);
        restored.restoreVirtualRuntimeData(loaded.saveVirtualRuntimeData());
        RVP_ProjectileAreaApi.Provider area = (w, a, b) -> fail("吊舱不应查询区域");
        RVP_ProjectileAreaApi.registerProvider(area);
        try {
            assertTrue(restored.isPodFireSupport());
            assertFalse(restored.enforceFlightArea(Vec3.ZERO, new Vec3(9, 0, 0)));
            assertFalse(RVP_ProjectileAreaApi.selfDestruct(restored));
            assertTrue(restored.isAlive());
        } finally {
            RVP_ProjectileAreaApi.unregisterProvider(area);
        }
    }
}
