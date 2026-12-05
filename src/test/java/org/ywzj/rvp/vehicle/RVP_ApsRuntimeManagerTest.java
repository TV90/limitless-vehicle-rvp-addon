package org.ywzj.rvp.vehicle;

import com.google.common.collect.ImmutableList;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.Team;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_BulletEntity;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationLevel;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;

import java.lang.reflect.Method;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 同时验证 APS 探测、延迟锁定和范围拦截共用的目标门。 */
class RVP_ApsRuntimeManagerTest {
    /** 不加载区块的弹体构造环境。 */
    private RVP_ProjectileSimulationLevel level;
    /** 生产环境使用的默认速度上下限和己方排除开关。 */
    private BoneApsConfig config;
    /** 通过原有过滤入口比对实际弹体数据。 */
    private static Method validTarget;

    @BeforeAll
    static void bootstrap() throws ReflectiveOperationException {
        RVP_ProjectileSimulationBootstrap.initialize();
        validTarget = RVP_ApsRuntimeManager.class.getDeclaredMethod(
                "isValidTarget", AbstractVehicle.class, BoneApsConfig.class, Entity.class);
        validTarget.setAccessible(true);
    }

    @BeforeEach
    void prepare() {
        level = RVP_ProjectileSimulationLevel.create(0, null);
        config = BoneApsConfig.parse(new JsonObject());
    }

    @Test
    void apsUsesPhysicalCaliberAndIncludesFortyMillimeters() throws ReflectiveOperationException {
        Carrier defense = carrier(null);
        assertFalse(valid(defense, round(RVP_EnumWeaponKind.MACHINEGUN, 39.9f, 100, null)));
        assertTrue(valid(defense, round(RVP_EnumWeaponKind.MACHINEGUN, 40, 1, null)));
        assertTrue(valid(defense, round(RVP_EnumWeaponKind.MACHINEGUN, 57, 1, null)));
        assertTrue(valid(defense, round(RVP_EnumWeaponKind.MISSILE, 7.62f, 1, null)));
    }

    @Test
    void apsRejectsDifferentCarrierOnSameTeam() throws ReflectiveOperationException {
        Scoreboard scoreboard = new Scoreboard();
        Team friendly = scoreboard.addPlayerTeam("friendly");
        Carrier defense = carrier(friendly);

        assertFalse(valid(defense, round(RVP_EnumWeaponKind.MACHINEGUN, 40, 1, carrier(friendly))));
        assertFalse(valid(defense, round(RVP_EnumWeaponKind.MACHINEGUN, 40, 1, defense)));
        assertTrue(valid(defense, round(RVP_EnumWeaponKind.MACHINEGUN, 40, 1,
                carrier(scoreboard.addPlayerTeam("opposing")))));
    }

    /** 使用弹体初始化读取物理口径和曳光口径，避免测试替代数据解析。 */
    private RVP_BaseBullet round(RVP_EnumWeaponKind kind, float caliber, float tracerCaliber, Carrier launcher) {
        var data = GsonUtil.GSON.fromJson("""
                {"effects_data":{"caliber":%s,"tracer_caliber":%s}}
                """.formatted(caliber, tracerCaliber), RVP_WeaponData.class);
        data.setWeaponKind(kind);
        data.setWeaponId(ResourceLocation.fromNamespaceAndPath("ywzj_rvp", "aps_test"));
        RVP_BaseBullet round = kind == RVP_EnumWeaponKind.MISSILE
                ? new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), level)
                : new RVP_BulletEntity(RVP_Entities.RVP_BULLET.get(), level);
        round.initFromWeapon(data, kind, launcher, null, Vec3.ZERO,
                new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, 2));
        return round;
    }

    /** 创建保留队伍关系的无驾驶载具测试对象。 */
    private Carrier carrier(Team team) {
        Carrier carrier = RVP_ProjectileSimulationBootstrap.environment(Carrier.class);
        carrier.setUUID(UUID.randomUUID());
        RVP_ProjectileSimulationBootstrap.write(Entity.class, carrier, "passengers", ImmutableList.of());
        carrier.team = team;
        return carrier;
    }

    /** 通过生产共用入口验证目标是否会被探测或拦截。 */
    private boolean valid(Carrier defense, RVP_BaseBullet projectile) throws ReflectiveOperationException {
        return (boolean) validTarget.invoke(null, defense, config, projectile);
    }

    /** 提供载具队伍，测试无需为其加载模型和驾驶席。 */
    private static final class Carrier extends WheeledVehicle {
        /** 测试输入的 Minecraft 队伍。 */
        private Team team;

        private Carrier() {
            super(null, null);
        }

        @Override
        public LivingEntity getDriver() {
            return null;
        }

        @Override
        public Team getTeam() {
            return team;
        }
    }
}
