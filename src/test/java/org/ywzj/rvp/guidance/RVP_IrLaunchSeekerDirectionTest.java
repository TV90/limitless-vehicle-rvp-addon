package org.ywzj.rvp.guidance;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class RVP_IrLaunchSeekerDirectionTest {
    @Test
    void linkedSeekerTracksTheSelectedStationAndKeepsTheVerticalLaunchAxis() {
        RVP_ProjectileSimulationBootstrap.initialize();
        var vehicle = RVP_ProjectileSimulationBootstrap.environment(WheeledVehicle.class);
        var launcher = station(vehicle, new Vec3(0, 1, 0));
        var cannon = station(vehicle, new Vec3(1, 0, 0));
        // 仿真车只提供站点，朝向解析仍走生产查找和双端共用的几何逻辑。
        RVP_ProjectileSimulationBootstrap.write(AbstractVehicle.class, vehicle, "partUnitMap", Map.of("cannon", cannon));
        var bound = guidance("cannon");
        assertSame(cannon, RVP_IrLockHelper.resolveLaunchSeekerDirectionStation(launcher, bound));
        assertEquals(cannon.worldVec(), RVP_IrLockHelper.resolveIrAcquireDir(launcher, bound));
        assertEquals(cannon.worldVec(), RVP_IrLockHelper.resolveIrBoresightDir(launcher, bound));

        cannon.direction = new Vec3(0, 0, -1);
        assertEquals(cannon.worldVec(), RVP_IrLockHelper.resolveIrAcquireDir(launcher, bound));
        assertEquals(cannon.worldVec(), RVP_IrLockHelper.resolveIrBoresightDir(launcher, bound));
        assertEquals(new Vec3(0, 1, 0), launcher.worldVec());
        assertEquals(launcher.worldVec(), RVP_IrLockHelper.resolveIrAcquireDir(launcher, guidance("missing")));
        assertEquals(launcher.worldVec(), RVP_IrLockHelper.resolveIrBoresightDir(launcher, guidance("")));
    }

    private static RVP_WeaponData guidance(String partId) {
        // 调用正式武器 Gson 适配器，确认字段从配置传到搜索和发射校验。
        return GsonUtil.GSON.fromJson("""
                {"guidance_data": {"guidance_type": "IR", "launch_seeker_direction_part": "%s"}}
                """.formatted(partId), RVP_WeaponData.class);
    }

    private static TestStation station(AbstractVehicle vehicle, Vec3 direction) {
        var station = RVP_ProjectileSimulationBootstrap.environment(TestStation.class);
        RVP_ProjectileSimulationBootstrap.write(PartUnit.class, station, "vehicle", vehicle);
        station.direction = direction;
        return station;
    }

    private static final class TestStation extends WeaponUnit {
        /** 仿真站的世界轴，代替结构模型外部输入。 */
        private Vec3 direction;

        private TestStation() {
            super(0, null, null);
        }

        @Override
        public Vec3 worldVec() {
            return direction;
        }

        @Override
        public Vec3 worldVec(float pitch, float yaw) {
            return direction;
        }
    }
}
