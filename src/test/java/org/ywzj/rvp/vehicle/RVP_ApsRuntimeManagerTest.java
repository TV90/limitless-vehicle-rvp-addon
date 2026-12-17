package org.ywzj.rvp.vehicle;

import com.google.common.collect.ImmutableList;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.Team;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.entity.gunner.GunnerEntity;
import org.ywzj.rvp.entity.gunner.ai.profile.RVP_EnumGunnerFaction;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_BulletEntity;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationLevel;
import org.ywzj.rvp.network.S2CApsHudSync;
import org.ywzj.rvp.supply.api.RVP_VehicleSupplyApi;
import org.ywzj.rvp.supply.api.RVP_VehicleSupplyApi.Reason;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 同时验证 APS 探测、延迟锁定和范围拦截共用的目标门。 */
class RVP_ApsRuntimeManagerTest {
    /** 不加载区块的弹体构造环境。 */
    private RVP_ProjectileSimulationLevel level;
    /** 生产环境使用的默认速度上下限和己方排除开关。 */
    private BoneApsConfig config;
    /** 测试角色使用不同的实体 ID，复现原版乘员列表的实体比较。 */
    private int nextEntityId = 10_000;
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
    void supplyPausePreservesProgressButConsumptionResetsIt() {
        // 用生产配置解析设置整车上限，沿用 600 刻补一发的默认时间。
        var data = new JsonObject();
        data.addProperty("ammo_max", 4);
        var settings = BoneApsConfig.parse(data);
        var car = carrier(null);
        var state = new RVP_ApsRuntimeManager.ApsState();
        state.ammoCurrent = 3;
        var permit = new AtomicReference<>(RVP_VehicleSupplyApi.ALLOW);
        RVP_VehicleSupplyApi.Provider provider = (vehicle, type) -> {
            assertEquals(car, vehicle);
            assertEquals(RVP_VehicleSupplyApi.Type.APS, type);
            return permit.get();
        };
        // 注册测试提供器，仅改变资格，进度全程走生产入口。
        RVP_VehicleSupplyApi.register(provider);
        try {
            for (int i = 0; i < 400; i++) RVP_ApsRuntimeManager.tickReload(car, state, settings);
            permit.set(RVP_VehicleSupplyApi.CONTESTED);
            assertEquals(Reason.CONTESTED, RVP_ApsRuntimeManager.tickReload(car, state, settings));
            permit.set(RVP_VehicleSupplyApi.OUTSIDE);
            for (int i = 0; i < 601; i++) {
                assertEquals(Reason.OUTSIDE, RVP_ApsRuntimeManager.tickReload(car, state, settings));
            }
            assertEquals(400, state.reloadProgress);
            assertEquals(3, state.ammoCurrent);
            // 点外消耗仍然扣余量，清零进度并同步当前原因。
            RVP_ApsRuntimeManager.onConsumed(car, state, settings);
            assertEquals(2, state.ammoCurrent);
            assertEquals(0, state.reloadProgress);
            assertEquals(Reason.OUTSIDE, state.lastHudReason);
            permit.set(RVP_VehicleSupplyApi.ALLOW);
            // 恢复资格后必须重等整发，最后一刻前失去资格仍不补。
            for (int i = 0; i < 599; i++) RVP_ApsRuntimeManager.tickReload(car, state, settings);
            permit.set(RVP_VehicleSupplyApi.DENY);
            assertEquals(Reason.UNAVAILABLE, RVP_ApsRuntimeManager.tickReload(car, state, settings));
            assertEquals(599, state.reloadProgress);
            assertEquals(2, state.ammoCurrent);
        } finally {
            // 归还注册槽，验证独立运行时保留原有计时。
            RVP_VehicleSupplyApi.unregister(provider);
        }
        assertEquals(Reason.NONE, RVP_ApsRuntimeManager.tickReload(car, state, settings));
        assertEquals(3, state.ammoCurrent);
        assertEquals(0, state.reloadProgress);
    }

    @Test
    void supplyProviderFailureCannotGrantProgress() {
        // 提供器异常和空结果均应拒绝，不得悄悄切回局外规则。
        var car = carrier(null);
        RVP_VehicleSupplyApi.Provider broken = (vehicle, type) -> { throw new IllegalStateException("测试异常"); };
        RVP_VehicleSupplyApi.Provider missing = (vehicle, type) -> null;
        for (var provider : java.util.List.of(broken, missing)) {
            RVP_VehicleSupplyApi.register(provider);
            try {
                // 确认重复注册会失败且错误解绑不能清掉有效提供器。
                assertThrows(IllegalStateException.class, () -> RVP_VehicleSupplyApi.register(provider));
                RVP_VehicleSupplyApi.unregister((vehicle, type) -> RVP_VehicleSupplyApi.ALLOW);
                assertEquals(RVP_VehicleSupplyApi.DENY, RVP_VehicleSupplyApi.query(car, RVP_VehicleSupplyApi.Type.APS));
            } finally {
                RVP_VehicleSupplyApi.unregister(provider);
            }
        }
    }

    @Test
    void apsHudRoundTripsEveryPublicReason() {
        // 数字完全相同时，暂停原因也必须经网络完整传递。
        for (Reason reason : Reason.values()) {
            var packet = new S2CApsHudSync(12, 2, 4, 600, 599, reason);
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                S2CApsHudSync.encode(packet, buffer);
                assertEquals(packet, S2CApsHudSync.decode(buffer));
                assertFalse(buffer.isReadable());
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    void angularCoverageSeparatesAzimuthAndElevation() {
        var data = new JsonObject();
        data.addProperty("yaw_half_angle", 55);
        data.addProperty("min_pitch", -15);
        data.addProperty("max_pitch", 5);
        BoneApsConfig sector = BoneApsConfig.parse(data);
        var facing = new Vec3(1, 0, 0);
        var rotation = sector.coverageRotation(facing);
        assertTrue(sector.covers(facing, BoneInfraredSearchConfig.direction(rotation, 55, -15).scale(24)));
        assertFalse(sector.covers(facing, BoneInfraredSearchConfig.direction(rotation, 56, 0).scale(24)));
        assertFalse(sector.covers(facing, BoneInfraredSearchConfig.direction(rotation, 0, 6).scale(24)));
        assertFalse(sector.covers(facing, facing.scale(33)));
        assertTrue(config.covers(facing, BoneInfraredSearchConfig.direction(rotation, 0, 20).scale(24)));
        assertFalse(sector.covers(facing, BoneInfraredSearchConfig.direction(rotation, 0, 20).scale(24)));
    }

    @Test
    void tacticalIffUsesAffiliationOfNonDrivingCrew() {
        Scoreboard scoreboard = new Scoreboard();
        Team friendly = scoreboard.addPlayerTeam("map_friends");
        Carrier vehicle = carrier(null);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, vehicle, "passengers", ImmutableList.of(player(friendly)));
        assertTrue(org.ywzj.rvp.ecm.RVP_EcmIff.isFriendlyVehicleFor(player(friendly), vehicle));
        assertFalse(org.ywzj.rvp.ecm.RVP_EcmIff.isFriendlyVehicleFor(player(null), vehicle));
    }

    @Test
    void standaloneRulesStillDistinguishNeutralAndFixedCrew() {
        Carrier observer = carrier(null);
        Carrier target = carrier(null);
        // 独立环境无人车辆沿用中立限制，不能因无队伍而被自动认敌。
        assertFalse(RVP_EcmIff.isHostileVehicle(observer, target));
        assertFalse(RVP_EcmIff.isHostileIllumination(target, observer));
        target.driver = gunner(RVP_EnumGunnerFaction.FRIENDLY);
        // 离开对局后立即恢复原有固定阵营规则。
        assertTrue(RVP_EcmIff.areVehiclesFriendly(observer, target));
        assertFalse(RVP_EcmIff.isHostileVehicle(observer, target));
        target.driver = gunner(RVP_EnumGunnerFaction.ENEMY);
        assertTrue(RVP_EcmIff.isHostileVehicle(observer, target));
        assertTrue(RVP_EcmIff.isHostileIllumination(target, observer));
    }

    @Test
    void apsIncomingAngleUsesDetectorOrigin() {
        RVP_BaseBullet incoming = round(RVP_EnumWeaponKind.MISSILE, 100, 1, null);
        // 弹体在原点向 +Z 飞行：探测器在 +Z 前方时夹角 0°，在 +X 侧方（以探测器而非车体为基准）时夹角 90°。
        assertTrue(RVP_ApsRuntimeManager.isIncomingProjectile(incoming, new Vec3(0, 0, 10)));
        assertFalse(RVP_ApsRuntimeManager.isIncomingProjectile(incoming, new Vec3(10, 0, 0)));
        RVP_BaseBullet angled = round(RVP_EnumWeaponKind.MISSILE, 100, 1, null);
        Vec3 detector = new Vec3(0, 0, 10);
        double within = Math.toRadians(74);
        angled.setDeltaMovement(new Vec3(Math.sin(within), 0, Math.cos(within)).scale(2));
        assertTrue(RVP_ApsRuntimeManager.isIncomingProjectile(angled, detector), "夹角 74° 以内应判定为来袭");
        double beyond = Math.toRadians(76);
        angled.setDeltaMovement(new Vec3(Math.sin(beyond), 0, Math.cos(beyond)).scale(2));
        assertFalse(RVP_ApsRuntimeManager.isIncomingProjectile(angled, detector), "夹角超过 75° 不判定为来袭");
        angled.setDeltaMovement(new Vec3(2, 0, 0));
        assertFalse(RVP_ApsRuntimeManager.isIncomingProjectile(angled, detector), "侧向飞过不算来袭弹药");
        angled.setDeltaMovement(new Vec3(0, 0, -2));
        assertFalse(RVP_ApsRuntimeManager.isIncomingProjectile(angled, detector), "远离探测器不算来袭弹药");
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

    @Test
    void apsRejectsRoundsAlliedToNonDrivingCrew() throws ReflectiveOperationException {
        Scoreboard scoreboard = new Scoreboard();
        Team friendly = scoreboard.addPlayerTeam("crew_team");
        Carrier defense = carrier(null);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, defense, "passengers", ImmutableList.of(player(friendly)));

        assertFalse(valid(defense, missileFrom(player(friendly), carrier(null))));
        assertTrue(valid(defense, missileFrom(player(scoreboard.addPlayerTeam("opponent")), carrier(null))));
    }

    @Test
    void apsTreatsPlayersAndFriendlyGunnersAsAlliesInBothDirections() throws ReflectiveOperationException {
        Carrier aiVehicle = carrier(null);
        aiVehicle.driver = gunner(RVP_EnumGunnerFaction.FRIENDLY);
        Carrier playerVehicle = carrier(null);
        playerVehicle.driver = player(null);

        assertFalse(valid(aiVehicle, missileFrom(playerVehicle.driver, playerVehicle)));
        assertFalse(valid(playerVehicle, missileFrom(null, aiVehicle)));
        assertTrue(valid(aiVehicle, missileFrom(gunner(RVP_EnumGunnerFaction.ENEMY), carrier(null))));
        assertTrue(valid(playerVehicle, missileFrom(player(null), carrier(null))));
    }

    @Test
    void teamGunnersUseTheirActualScoreboardTeams() throws ReflectiveOperationException {
        Scoreboard scoreboard = new Scoreboard();
        Team blue = scoreboard.addPlayerTeam("blue");
        Team red = scoreboard.addPlayerTeam("red");
        Carrier defense = carrier(blue);
        TestGunner operator = gunner(RVP_EnumGunnerFaction.TEAM);
        operator.team = blue;
        defense.driver = operator;
        Carrier other = carrier(red);
        TestGunner shooter = gunner(RVP_EnumGunnerFaction.TEAM);
        shooter.team = red;
        other.driver = shooter;

        // 调用生产拦截门，发射者存在与缺失时都须识别对方队伍。
        assertTrue(valid(defense, missileFrom(shooter, other)));
        assertTrue(valid(defense, missileFrom(null, other)));
        shooter.team = blue;
        other.team = blue;
        assertFalse(valid(defense, missileFrom(shooter, other)));
        assertFalse(valid(defense, missileFrom(null, other)));
    }

    private RVP_BaseBullet missileFrom(LivingEntity owner, Carrier launcher) {
        RVP_BaseBullet missile = round(RVP_EnumWeaponKind.MISSILE, 100, 1, launcher);
        missile.setOwner(owner);
        return missile;
    }

    private TestPlayer player(Team team) {
        TestPlayer player = RVP_ProjectileSimulationBootstrap.environment(TestPlayer.class);
        player.setId(nextEntityId++);
        player.setUUID(UUID.randomUUID());
        player.team = team;
        return player;
    }

    private TestGunner gunner(RVP_EnumGunnerFaction faction) {
        TestGunner gunner = RVP_ProjectileSimulationBootstrap.environment(TestGunner.class);
        gunner.setId(nextEntityId++);
        gunner.setUUID(UUID.randomUUID());
        gunner.faction = faction;
        return gunner;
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
        carrier.setId(nextEntityId++);
        carrier.setUUID(UUID.randomUUID());
        RVP_ProjectileSimulationBootstrap.write(Entity.class, carrier, "passengers", ImmutableList.of());
        // 测试弹体在原点以 +Z 飞行；宿主置于 +Z 10 格处，使正对弹道满足来袭角判定。
        RVP_ProjectileSimulationBootstrap.write(Entity.class, carrier, "position", new Vec3(0, 0, 10));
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
        /** 测试输入的驾驶员，和载具上的其他乘员区分。 */
        private LivingEntity driver;

        private Carrier() {
            super(null, null);
        }

        @Override
        public LivingEntity getDriver() {
            return driver;
        }

        @Override
        public Team getTeam() {
            return team;
        }
    }

    private static final class TestPlayer extends Player {
        /** 测试输入的记分板队伍。 */
        private Team team;

        private TestPlayer() {
            super(null, BlockPos.ZERO, 0, new GameProfile(UUID.randomUUID(), "aps_test"));
        }

        @Override public Team getTeam() { return team; }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return false; }
    }

    private static final class TestGunner extends GunnerEntity {
        /** 测试输入的 Gunner 阵营。 */
        private RVP_EnumGunnerFaction faction;
        /** TEAM 炮手使用的记分板队伍。 */
        private Team team;

        private TestGunner() { super(null, null); }

        @Override public RVP_EnumGunnerFaction getProfileFaction() { return faction; }
        @Override public Team getTeam() { return team; }
    }
}
