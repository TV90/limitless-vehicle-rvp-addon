package org.ywzj.rvp.entity.projectile;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.dircm.RVP_DircmRuntimeManager;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.entity.gunner.GunnerEntity;
import org.ywzj.rvp.entity.gunner.ai.profile.RVP_EnumGunnerFaction;
import org.ywzj.rvp.guidance.RVP_OpticalTargeting;
import org.ywzj.rvp.guidance.RVP_AtvBindings;
import org.ywzj.rvp.hitl.RVP_HitlLockSnapshot;
import org.ywzj.rvp.server.hitl.RVP_HitlRadioPath;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.api.entity.SightObstruction;
import org.ywzj.vehicle.entity.misc.VehiclePart;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.custom.serialize.GsonUtil;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RVP_OpticalGameplayTest {
    @BeforeAll
    static void bootstrap() {
        RVP_ProjectileSimulationBootstrap.initialize();
    }

    /** RADIO 链路刚被阻断及持续到切断时都先同步会话，然后在父类制导前退出。 */
    @Test
    void blockedAndSeveredHitlLinkSyncsBeforeReturningFromGuidance() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var missile = new Missile(level, "HITL_TV");
        var target = vehicle(level, 0, 40, false);
        // 由生产的无线链路检查设置阻断与切断标志；当前目标用来区分两次状态变化。
        missile.setTargetEntity(target);
        missile.ecmActiveJamRemainTick = 40;
        missile.guide(4);
        assertTrue(missile.rvp$isHitlActive());
        assertSame(target, missile.getTargetEntity());
        assertEquals(RVP_HitlLockSnapshot.EMPTY, missile.rvp$getHitlLockSnapshot());
        assertNull(missile.getActiveSourceType());
        assertEquals(4, RVP_ProjectileSimulationBootstrap.read(RVP_MissileEntity.class, missile, "hitlLastSentLockTick"));

        for (int tick = 5; tick <= 43; tick++) missile.guide(tick);
        // 第 40 个阻断刻清目标、关闭会话，并同步切断边沿；期间未执行父类的 HITL 制导源。
        assertFalse(missile.rvp$isHitlActive());
        assertNull(missile.getTargetEntity());
        assertNull(missile.getActiveSourceType());
        assertEquals(true, RVP_ProjectileSimulationBootstrap.read(RVP_MissileEntity.class, missile, "hitlLinkLastSentSevered"));
        assertEquals(43, RVP_ProjectileSimulationBootstrap.read(RVP_MissileEntity.class, missile, "hitlLastSentLockTick"));
    }

    @Test
    void delayedFirstTickCannotClaimAnotherPlayersOrNewerView() {
        var a = RVP_ProjectileSimulationBootstrap.environment(net.minecraft.server.level.ServerPlayer.class);
        var b = RVP_ProjectileSimulationBootstrap.environment(net.minecraft.server.level.ServerPlayer.class);
        a.setId(310);
        b.setId(311);
        UUID old = UUID.randomUUID(), next = UUID.randomUUID();
        org.ywzj.rvp.server.hitl.RVP_HitlRemoteViewService.selectView(a, old);
        org.ywzj.rvp.server.hitl.RVP_HitlRemoteViewService.selectView(b, old);
        org.ywzj.rvp.server.hitl.RVP_HitlRemoteViewService.selectView(a, next);
        for (int i = 0; i < 5; i++) {
            assertFalse(org.ywzj.rvp.server.hitl.RVP_HitlRemoteViewService.ownsView(a, old));
            assertTrue(org.ywzj.rvp.server.hitl.RVP_HitlRemoteViewService.ownsView(a, next));
            assertTrue(org.ywzj.rvp.server.hitl.RVP_HitlRemoteViewService.ownsView(b, old));
        }
    }

    @Test
    void blockedGameEntityFollowedByFiveClearViewsStartsWithFreshCounters() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var list = RVP_ProjectileSimulationBootstrap.environment(net.minecraft.server.dedicated.DedicatedPlayerList.class);
        RVP_ProjectileSimulationBootstrap.write(net.minecraft.server.MinecraftServer.class, level.getServer(), "playerList", list);
        RVP_ProjectileSimulationBootstrap.write(net.minecraft.server.players.PlayerList.class, list, "viewDistance", 32);
        var parent = vehicle(level, 0, 0, false);
        var old = new Missile(level, "HITL_TV", parent);
        old.setPos(0, -3, 5);
        old.guide(1);
        assertEquals(true, RVP_ProjectileSimulationBootstrap.read(RVP_MissileEntity.class, old, "hitlLinkBlocked"));
        for (int i = 1; i <= 5; i++) {
            var fresh = new Missile(level, "HITL_TV", parent);
            fresh.setPos(0, 9, i);
            fresh.guide(1);
            old.guide(i + 1);
            assertEquals(false, RVP_ProjectileSimulationBootstrap.read(RVP_MissileEntity.class, fresh, "hitlLinkBlocked"));
            assertEquals(0, RVP_ProjectileSimulationBootstrap.read(RVP_MissileEntity.class, fresh, "hitlLinkBlockedTicks"));
            assertEquals(i + 1, RVP_ProjectileSimulationBootstrap.read(RVP_MissileEntity.class, old, "hitlLinkBlockedTicks"));
        }
    }

    @Test
    void zoomConfirmedByLauncherSurvivesFirstGuidanceTickAndSave() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var target = vehicle(level, 0, 100, false);
        target.setBoundingBox(new AABB(-0.45, 8.55, 99, 0.45, 9.45, 101));
        var normal = new Missile(level, "TV");
        normal.opticalTrack().designate(target, target.position(), false);
        normal.guide(5);
        assertNull(normal.getTargetEntity());
        var zoomed = new Missile(level, "TV");
        zoomed.opticalTrack().designate(target, target.position(), false, 12f);
        zoomed.guide(5);
        assertSame(target, zoomed.getTargetEntity());
        var tag = new CompoundTag();
        zoomed.opticalTrack().save(tag);
        var restored = new Missile(level, "TV");
        restored.opticalTrack().load(tag);
        restored.guide(6);
        assertSame(target, restored.getTargetEntity());
    }

    @Test
    void consecutiveTvShotsRetainTheirOwnTargetsAndTrackThroughVideoLoss() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var first = vehicle(level, 0, 40, false);
        var second = vehicle(level, 4, 55, false);
        var a = new Missile(level, "TV");
        var b = new Missile(level, "TV");
        a.opticalTrack().designate(first, first.position(), false);
        b.opticalTrack().designate(second, second.position(), false);
        a.guide(5);
        b.guide(5);
        assertSame(first, a.getTargetEntity());
        assertSame(second, b.getTargetEntity());

        var carrierBelowTerrain = new Vec3(0, -10, -10);
        assertEquals(RVP_HitlRadioPath.Result.BLOCKED,
                RVP_HitlRadioPath.check(level, a, carrierBelowTerrain, a.position()));
        RVP_ProjectileSimulationBootstrap.write(RVP_MissileEntity.class, a, "hitlLinkBlocked", true);
        place(first, 2, 40);
        a.guide(6);
        assertSame(first, a.getTargetEntity());
        assertTrue(a.getTargetPos().x > 1.9);
        assertEquals(RVP_HitlLockSnapshot.EMPTY, a.rvp$getHitlLockSnapshot());
        assertSame(second, b.getTargetEntity());
        RVP_ProjectileSimulationBootstrap.write(RVP_MissileEntity.class, a, "hitlLinkBlocked", false);
        assertEquals(first.getId(), a.rvp$getHitlLockSnapshot().entityId());
    }

    @Test
    void partialAndCompleteSmokeLowerConfidenceAndCannotRetargetTv() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var target = vehicle(level, 0, 40, false);
        var distractor = vehicle(level, 4, 35, false);
        var a = new Missile(level, "TV");
        a.opticalTrack().designate(target, target.position(), false);
        a.guide(5);
        assertSame(target, a.getTargetEntity());
        Vec3 lastVisible = a.getTargetPos();

        var smoke = new Smoke(level);
        level.addObserver(smoke);
        smoke.setBoundingBox(new AABB(-1.5, 9.05, 19, 1.5, 12, 21));
        var range = a.getRvpData().getGuidanceData().getGuidanceTargetDistanceRange();
        var view = new RVP_OpticalTargeting.View(a.position(), new Vec3(0, 0, 1));
        float partial = RVP_OpticalTargeting.sample(a, view, target, range, 30).confidence();
        assertEquals(0.8f, partial);

        // 上下各挡住两个角时，中心独占 60%。
        var lowerSmoke = new Smoke(level);
        lowerSmoke.setBoundingBox(new AABB(-1.5, 7, 19, 1.5, 8.95, 21));
        level.addObserver(lowerSmoke);
        assertEquals(0.6f, RVP_OpticalTargeting.sample(a, view, target, range, 30).confidence());

        // 窄遮挡只覆盖中心，剩下的四个角共占 40%。
        lowerSmoke.setBoundingBox(new AABB(-1.5, 7, -21, 1.5, 8.95, -19));
        smoke.setBoundingBox(new AABB(-0.1, 8.95, 19, 0.1, 9.05, 21));
        assertEquals(0.4f, RVP_OpticalTargeting.sample(a, view, target, range, 30).confidence());

        smoke.setBoundingBox(new AABB(-1.5, 7, 19, 1.5, 12, 21));
        assertEquals(0f, RVP_OpticalTargeting.sample(a, view, target, range, 30).confidence());
        assertTrue(RVP_OpticalTargeting.sample(a, view, distractor, range, 30).confidence() > 0.65f);
        a.guide(6);
        assertNull(a.getTargetEntity());
        assertEquals(lastVisible, a.getTargetPos());
        assertEquals(RVP_HitlLockSnapshot.Status.OCCLUDED, a.rvp$getHitlLockSnapshot().status());
        a.guide(19);
        assertNull(a.getTargetPos());
        smoke.setBoundingBox(new AABB(-1.5, 7, -20, 1.5, 12, -19));
        a.guide(20);
        assertSame(target, a.getTargetEntity());
    }

    @Test
    void tvBombTracksAtSeventyDegreesButKeepsBombMotion() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var data = GsonUtil.GSON.fromJson("""
                {"type":"rvp:bomb","life":300,"projectile_data":{"velocity":1,"max_speed":3,"gravity":-0.02},
                 "guidance_data":{"guidance_type":"TV","guidance_tick_range":"[[5,inf]]",
                  "guidance_target_distance_range":"[[0,120]]","max_guidance_angle":80,
                  "allow_missile_view":true,"enable_inertial_guidance":false}}
                """, RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.BOMB);
        data.setWeaponId(ResourceLocation.tryParse("rvp:tv_bomb_probe"));
        // 按游戏生成路径传入炸弹注册类型，核对服务端跟踪能力和客户端生成类型。
        var projectile = org.ywzj.rvp.weapon.core.RVP_ProjectileEntityFactory.create(
                RVP_EnumWeaponKind.BOMB, RVP_Entities.RVP_BOMB.get(), level, data);
        var shot = assertInstanceOf(RVP_MissileEntity.class, projectile);
        assertSame(RVP_Entities.RVP_MISSILE.get(), shot.getType());
        shot.initFromWeapon(data, RVP_EnumWeaponKind.BOMB, null, null, new Vec3(0, 9, 0),
                new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, 1));
        assertFalse(shot.isMissile());
        assertEquals(-0.02f, shot.getResolvedWeaponConfig().getGravity());
        var point = new Vec3(55, 9, 20);
        shot.initializeLaunchTarget(null, point, null);
        shot.tickCount = 5;
        level.observeTick(5);
        shot.tickGuidance();
        assertEquals(point, shot.getTargetPos());
        assertEquals(org.ywzj.rvp.guidance.RVP_EnumGuidanceType.TV, shot.getActiveSourceType());
    }

    /** 夹角 45° 的地面点位于单侧 60° 内，若再次把维持角折半，本用例会丢失该点。 */
    @Test
    void tvMaintainsAcrossTheFullConfiguredHalfAngle() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var inside = new Missile(level, "TV");
        var outside = new Missile(level, "TV");
        var point = new Vec3(35, 9, 35);
        inside.opticalTrack().designate(null, point, false);
        outside.opticalTrack().designate(null, new Vec3(50, 9, 20), false);
        inside.guide(5);
        outside.guide(5);
        assertEquals(point, inside.getTargetPos());
        assertNull(outside.getTargetPos());
    }

    @Test
    void dircmClearsTvEntityAndGroundLocksWithoutAffectingTheOtherShot() throws ReflectiveOperationException {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var target = vehicle(level, 0, 40, false);
        var entityShot = new Missile(level, "TV");
        var groundShot = new Missile(level, "TV");
        var point = new Vec3(8, 9, 45);
        entityShot.opticalTrack().designate(target, target.position(), false);
        groundShot.opticalTrack().designate(null, point, false);
        entityShot.guide(5);
        groundShot.guide(5);
        assertSame(target, entityShot.getTargetEntity());
        assertEquals(point, groundShot.getTargetPos());

        // 调用通道命中后的真实干扰入口，验证每发弹的目标记忆互不影响。
        applyDircm(target, entityShot);
        assertEquals(point, groundShot.getTargetPos());
        applyDircm(target, groundShot);
        for (var missile : List.of(entityShot, groundShot)) {
            assertOpticalJam(missile);
            // 按实体 NBT 读回同配置新弹，仍可见的旧目标和旧定点都不能在下一刻重新出现。
            var tag = missile.saveWithoutId(new CompoundTag());
            assertFalse(tag.hasUUID("rvp_optical_target"));
            assertFalse(tag.contains("rvp_optical_ground_x"));
            var restored = new Missile(level, "TV");
            restored.load(tag);
            restored.guide(1);
            assertNull(restored.getTargetEntity());
            assertNull(restored.getTargetPos());
            assertNull(restored.getLastGuidancePos());
            assertEquals(RVP_HitlLockSnapshot.EMPTY, restored.opticalTrack().snapshot());
            for (int tick = 6; tick < 65; tick++) {
                RVP_DircmRuntimeManager.tickJammedProjectile(missile);
                missile.guide(tick);
            }
            assertTrue(missile.dircmJammed);
            assertEquals(1, missile.dircmJamRemainTick);
            RVP_DircmRuntimeManager.tickJammedProjectile(missile);
            missile.guide(65);
            assertFalse(missile.dircmJammed);
            assertEquals(RVP_HitlLockSnapshot.EMPTY, missile.rvp$getHitlLockSnapshot());
            assertNull(missile.getTargetEntity());
            assertNull(missile.getTargetPos());
        }
    }

    @Test
    void expiringDircmClearsOnlyTheCurrentTargetAndMemory() throws ReflectiveOperationException {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var target = vehicle(level, 0, 40, false);
        var missile = new Missile(level, "TV");
        applyDircm(target, missile);
        for (int tick = 1; tick < 60; tick++) RVP_DircmRuntimeManager.tickJammedProjectile(missile);
        assertEquals(1, missile.dircmJamRemainTick);
        // 在结束边界置入彼此可辨的状态；只清当前目标与记忆的分支应保留另两处身份。
        missile.rvp$setActiveSeekerDesignatedTarget(target);
        missile.setTargetPos(target.position());
        missile.opticalTrack().designate(target, null, false);
        RVP_DircmRuntimeManager.tickJammedProjectile(missile);
        assertFalse(missile.dircmJammed);
        assertFalse(missile.dircmHitlTemporary);
        assertEquals(0, missile.dircmJamRemainTick);
        assertEquals(0.0, missile.jammingStrength);
        assertEquals(0.0, missile.jammingSideSign);
        assertNull(missile.getTargetEntity());
        assertNull(missile.getTargetPos());
        assertNull(missile.getLastGuidancePos());
        assertSame(target, missile.rvp$getActiveSeekerDesignatedTargetEntity());
        var track = new CompoundTag();
        missile.opticalTrack().save(track);
        assertEquals(target.getUUID(), track.getUUID("rvp_optical_target"));
    }

    @Test
    void atvSearchesAgainAfterTheDircmWhiteout() throws ReflectiveOperationException {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var original = vehicle(level, 0, 26, false);
        var replacement = vehicle(level, 6, 35, false);
        var missile = new Missile(level, "ATV");
        missile.opticalTrack().bindModels(List.of(MODEL));
        missile.guide(5);
        assertSame(original, missile.getTargetEntity());
        applyDircm(original, missile);
        assertOpticalJam(missile);

        // 原目标退出观察范围后，恢复的 ATV 应能锁定当前可见的空车。
        place(original, 60, 0);
        for (int tick = 6; tick < 65; tick++) {
            RVP_DircmRuntimeManager.tickJammedProjectile(missile);
            missile.guide(tick);
        }
        assertTrue(missile.dircmJammed);
        assertNull(missile.getTargetEntity());
        RVP_DircmRuntimeManager.tickJammedProjectile(missile);
        missile.setDeltaMovement(0, 0, 1);
        missile.guide(65);
        assertSame(replacement, missile.getTargetEntity());
        assertEquals(replacement.getId(), missile.rvp$getHitlLockSnapshot().entityId());
    }

    private static void applyDircm(AbstractVehicle source, Missile missile) throws ReflectiveOperationException {
        var method = RVP_DircmRuntimeManager.class.getDeclaredMethod("applyJam", AbstractVehicle.class, RVP_BaseBullet.class);
        method.setAccessible(true);
        method.invoke(null, source, missile);
    }

    private static void assertOpticalJam(Missile missile) {
        assertTrue(missile.dircmJammed);
        assertTrue(missile.dircmHitlTemporary);
        assertEquals(60, missile.dircmJamRemainTick);
        assertEquals(60, RVP_DircmRuntimeManager.resolveHitlJamTotal(missile));
        assertEquals(0, missile.dircmSelfDestructTick);
        assertEquals(RVP_HitlLockSnapshot.Status.DIRCM, missile.rvp$getHitlLockSnapshot().status());
        assertEquals(-1, missile.rvp$getHitlLockSnapshot().entityId());
        assertNull(missile.getTargetEntity());
        assertNull(missile.getTargetPos());
        assertNull(missile.getLastGuidancePos());
    }

    @Test
    void darkUnlitTargetsVanishInWhiteLightAndThermalStillRespectsSmoke() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        level.setOpticalTestLight(0.5f, 0, 0);
        var target = vehicle(level, 0, 36, false);
        var atv = new Missile(level, "ATV");
        atv.opticalTrack().bindModels(List.of(MODEL));
        var tv = new Missile(level, "TV");
        var view = new RVP_OpticalTargeting.View(tv.position(), new Vec3(0, 0, 1));
        var range = tv.getRvpData().getGuidanceData().getGuidanceTargetDistanceRange();

        assertEquals(0.1f, RVP_OpticalTargeting.lightFactor(level, target.position(), false));
        var dark = RVP_OpticalTargeting.scanDisplayed(tv, null, view, range, 30, false, entity -> 0);
        assertEquals(0.1f, dark.get(0).lighting());
        assertFalse(RVP_OpticalTargeting.canDisplay(
                RVP_OpticalTargeting.scopeConfidence(dark.get(0), view, 1f, false)));
        level.setOpticalTestLight(0.5f, 15, 0);
        assertEquals(0.22f, RVP_OpticalTargeting.lightFactor(level, target.position(), false), 0.0001f);
        assertSame(target, RVP_OpticalTargeting.scanDisplayed(tv, null, view, range, 30, false, entity -> 0).get(0).entity());
        level.setOpticalTestLight(0.5f, 0, 2);
        assertEquals(0.22f, RVP_OpticalTargeting.lightFactor(level, target.position(), false), 0.0001f);
        assertEquals(1f, RVP_OpticalTargeting.lightFactor(level, target.position(), true));
        var warm = RVP_OpticalTargeting.scanDisplayed(tv, null, view, range, 30, true, entity -> 0);
        assertSame(target, warm.get(0).entity());
        tv.opticalTrack().designate(target, target.position(), true);
        tv.guide(5);
        assertSame(target, tv.getTargetEntity());
        atv.guide(5);
        assertNull(atv.getTargetEntity());

        level.setOpticalTestLight(0.5f, 0, 5);
        assertEquals(0.40f, RVP_OpticalTargeting.lightFactor(level, target.position(), false), 0.0001f);
        level.setOpticalTestLight(0.5f, 0, 15);
        assertEquals(1f, RVP_OpticalTargeting.lightFactor(level, target.position(), false));
        atv.guide(10);
        assertSame(target, atv.getTargetEntity());

        var smoke = new Smoke(level);
        smoke.setBoundingBox(new AABB(-3, 7, 18, 3, 12, 19));
        level.addObserver(smoke);
        assertTrue(RVP_OpticalTargeting.scanDisplayed(tv, null, view, range, 30, true, entity -> 0).isEmpty());
        tv.guide(20);
        assertNull(tv.getTargetEntity());
    }

    private static final RVP_AtvBindings.Key MODEL =
            new RVP_AtvBindings.Key(true, ResourceLocation.tryParse("rvp:optical_target"));

    @Test
    void mobListUsesRegistryTypeAndSkipsVehicle() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var observer = new Missile(level, "ATV");
        var mob = driver(RVP_EnumGunnerFaction.ENEMY);
        mob.model = EntityType.PIG;
        RVP_ProjectileSimulationBootstrap.write(Entity.class, mob, "dimensions", EntityDimensions.scalable(2, 2));
        RVP_ProjectileSimulationBootstrap.write(Entity.class, mob, "level", level);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, mob, "position", new Vec3(4, 8, 18));
        RVP_ProjectileSimulationBootstrap.write(Entity.class, mob, "passengers", com.google.common.collect.ImmutableList.of());
        mob.setUUID(UUID.randomUUID());
        mob.setId(1_100_010);
        mob.setBoundingBox(new AABB(3, 8, 17, 5, 10, 19));
        level.addObserver(mob);
        vehicle(level, 0, 35, false);
        observer.opticalTrack().bindModels(List.of(new RVP_AtvBindings.Key(false, ResourceLocation.tryParse("minecraft:pig"))));
        observer.guide(5);
        assertSame(mob, observer.getTargetEntity());
    }

    @Test
    void emptyAndOtherModelNeverMatchAndSnapshotSurvivesReload() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var skipped = vehicle(level, 0, 32, false);
        skipped.model = ResourceLocation.tryParse("rvp:different");
        var selected = vehicle(level, 8, 40, false);
        var empty = new Missile(level, "ATV");
        empty.guide(5);
        assertNull(empty.getTargetEntity());
        var list = new java.util.ArrayList<>(List.of(MODEL));
        empty.opticalTrack().bindModels(list);
        list.clear();
        var nbt = new CompoundTag();
        empty.opticalTrack().save(nbt);
        var restored = new Missile(level, "ATV");
        restored.opticalTrack().load(nbt);
        restored.guide(10);
        assertSame(selected, restored.getTargetEntity());
        assertNotSame(skipped, restored.getTargetEntity());
    }

    @Test
    void atvAcquiresAnUnoccupiedVehicleWithoutAPrelaunchLock() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var missile = new Missile(level, "ATV");
        missile.opticalTrack().bindModels(List.of(MODEL));
        var neutral = vehicle(level, 1, 26, false);
        var tiny = vehicle(level, 0, 24, false);
        // 刚超过 0.2% 的目标可参与评分，但即便无遮挡且明亮也达不到 0.65。
        tiny.setBoundingBox(new AABB(-0.04, 8.96, 23.96, 0.04, 9.04, 24.04));
        assertNull(missile.getTargetEntity());
        missile.guide(5);
        assertSame(neutral, missile.getTargetEntity());
    }

    @Test
    void atvSkipsFriendlyAiInTheGunnerSeat() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var carrier = vehicle(level, 0, 0, false);
        var missile = new Missile(level, "ATV", carrier);
        missile.opticalTrack().bindModels(List.of(MODEL));
        var friendly = vehicle(level, 0, 26, false);
        var crew = com.google.common.collect.ImmutableList.of(driver(RVP_EnumGunnerFaction.FRIENDLY));
        RVP_ProjectileSimulationBootstrap.write(Entity.class, friendly, "passengers", crew);
        missile.guide(5);
        assertNull(missile.getTargetEntity());
    }

    @Test
    void atvWithFriendlyAiPilotSkipsFriendlyAndSmokeButStillAcquiresEnemy() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var carrier = vehicle(level, 0, 0, false);
        var missile = new Missile(level, "ATV", carrier);
        missile.opticalTrack().bindModels(List.of(MODEL));
        carrier.driver = driver(RVP_EnumGunnerFaction.FRIENDLY);
        var friendly = vehicle(level, 0, 26, false);
        friendly.driver = driver(RVP_EnumGunnerFaction.FRIENDLY);
        var unseen = vehicle(level, -5, 40, false);
        unseen.driver = driver(RVP_EnumGunnerFaction.ENEMY);
        var visible = vehicle(level, 7, 45, false);
        visible.driver = driver(RVP_EnumGunnerFaction.ENEMY);
        assertTrue(RVP_EcmIff.areVehiclesFriendly(carrier, visible));
        var smoke = new Smoke(level);
        smoke.setBoundingBox(new AABB(-4, 6, 19, -1.1, 13, 21));
        level.addObserver(smoke);
        assertNull(missile.getTargetEntity());
        missile.guide(5);
        assertSame(visible, missile.getTargetEntity());
        assertNotSame(unseen, missile.getTargetEntity());
        assertNotSame(friendly, missile.getTargetEntity());
    }

    @Test
    void recognitionOmitsDetachedPartsAndMountedCrewButShowsDismountedCrew() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var observer = new Missile(level, "ATV");
        observer.opticalTrack().bindModels(List.of(MODEL));
        var vehicle = vehicle(level, 0, 40, false);
        var crew = driver(RVP_EnumGunnerFaction.ENEMY);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, crew, "level", level);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, crew, "vehicle", vehicle);
        crew.setUUID(UUID.randomUUID());
        RVP_ProjectileSimulationBootstrap.write(Entity.class, crew, "position", new Vec3(0, 8, 40));
        crew.setId(1_100_002);
        crew.setBoundingBox(new AABB(-0.4, 8, 39.7, 0.4, 9.8, 40.3));
        level.addObserver(crew);
        var fragment = RVP_ProjectileSimulationBootstrap.environment(TestFragment.class);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, fragment, "level", level);
        fragment.setUUID(UUID.randomUUID());
        RVP_ProjectileSimulationBootstrap.write(Entity.class, fragment, "position", new Vec3(5, 8, 19));
        fragment.setId(1_100_003);
        fragment.setBoundingBox(new AABB(4, 8, 18, 6, 10, 20));
        level.addObserver(fragment);

        var view = new RVP_OpticalTargeting.View(observer.position(), new Vec3(0, 0, 1));
        var range = observer.getRvpData().getGuidanceData().getGuidanceTargetDistanceRange();
        var contacts = RVP_OpticalTargeting.scanDisplayed(observer, null, view, range, 30, false, entity -> 0);
        assertEquals(List.of(vehicle), contacts.stream().map(RVP_OpticalTargeting.Contact::entity).toList());
        assertFalse(RVP_OpticalTargeting.isCandidate(observer, null, fragment, true));
        observer.guide(5);
        assertSame(vehicle, observer.getTargetEntity());

        // 下车并走出车体遮挡后，人员应重新进入识别候选。
        RVP_ProjectileSimulationBootstrap.write(Entity.class, crew, "vehicle", null);
        crew.setBoundingBox(new AABB(5.6, 8, 31.7, 6.4, 9.8, 32.3));
        contacts = RVP_OpticalTargeting.scanDisplayed(observer, null, view, range, 30, false, entity -> 0);
        assertTrue(contacts.stream().anyMatch(contact -> contact.entity() == crew));
    }

    @Test
    void displayedScanUsesScreenPriorityAndChecksAtMostFifteenCandidates() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var observer = new Missile(level, "TV");
        var view = new RVP_OpticalTargeting.View(observer.position(), new Vec3(0, 0, 1));
        var vehicles = java.util.stream.IntStream.rangeClosed(0, 20)
                .mapToObj(i -> vehicle(level, (i - 10) * 6, 80 + i, false)).toList();
        var contacts = RVP_OpticalTargeting.scanDisplayed(observer, null, view,
                observer.getRvpData().getGuidanceData().getGuidanceTargetDistanceRange(), 50, false,
                entity -> entity == vehicles.get(20) ? Double.POSITIVE_INFINITY : 100 - entity.position().z);
        var expected = java.util.stream.IntStream.range(0, 15).mapToObj(i -> vehicles.get(19 - i)).toList();
        assertEquals(expected, contacts.stream().map(RVP_OpticalTargeting.Contact::entity).toList());
    }

    private static Vehicle vehicle(RVP_ProjectileSimulationLevel level, double x, double z, boolean occupied) {
        var target = RVP_ProjectileSimulationBootstrap.environment(Vehicle.class);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, target, "level", level);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, target, "passengers", com.google.common.collect.ImmutableList.of());
        place(target, x, z);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, target, "dimensions", EntityDimensions.scalable(2, 2));
        target.setUUID(UUID.randomUUID());
        target.setId(1_000_000 + (int) z);
        if (occupied) target.driver = RVP_ProjectileSimulationBootstrap.environment(
                org.ywzj.rvp.entity.gunner.GunnerEntity.class);
        level.addObserver(target);
        return target;
    }

    private static TestGunner driver(RVP_EnumGunnerFaction faction) {
        TestGunner gunner = RVP_ProjectileSimulationBootstrap.environment(TestGunner.class);
        gunner.faction = faction;
        return gunner;
    }

    private static void place(Vehicle target, double x, double z) {
        RVP_ProjectileSimulationBootstrap.write(Entity.class, target, "position", new Vec3(x, 8, z));
        target.setBoundingBox(new AABB(x - 2, 8, z - 2, x + 2, 10, z + 2));
    }

    private static final class Vehicle extends WheeledVehicle {
        private LivingEntity driver;
        private Vehicle() { super(null, null); }
        @Override public LivingEntity getDriver() { return driver; }
        @Override public net.minecraft.world.scores.Team getTeam() { return null; }
        @Override public boolean isAlive() { return true; }
        private ResourceLocation model;
        @Override public ResourceLocation getVehicleId() {
            return model != null ? model : ResourceLocation.tryParse("rvp:optical_target");
        }
        @Override public List<org.ywzj.vehicle.vehicle.part.PartUnit<?>> getPartUnits() { return List.of(); }
        @Override public List<org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB> getVehicleCubeOBBs() { return List.of(); }
        @Override public boolean isPickable() { return true; }
    }

    private static final class TestGunner extends GunnerEntity {
        private RVP_EnumGunnerFaction faction;
        private TestGunner() { super(null, null); }
        private EntityType<?> model;
        @Override public EntityType<?> getType() { return model == null ? super.getType() : model; }
        @Override public RVP_EnumGunnerFaction getProfileFaction() { return faction; }
        @Override public boolean isAlive() { return true; }
        @Override public boolean isPickable() { return true; }
    }

    private static final class TestFragment extends VehiclePart {
        private TestFragment() { super(null, null); }
        @Override public boolean isAlive() { return true; }
        @Override public boolean isPickable() { return true; }
        @Override public List<org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB> getVehicleCubeOBBs() { return List.of(); }
    }

    private static final class Smoke extends Marker implements SightObstruction {
        private Smoke(RVP_ProjectileSimulationLevel level) { super(EntityType.MARKER, level); }
    }

    private static final class Missile extends RVP_MissileEntity {
        private Missile(RVP_ProjectileSimulationLevel level, String guidance) {
            this(level, guidance, null);
        }

        private Missile(RVP_ProjectileSimulationLevel level, String guidance, Vehicle carrier) {
            super(RVP_Entities.RVP_MISSILE.get(), level);
            var data = GsonUtil.GSON.fromJson("""
                    {"type":"rvp:missile","life":300,"projectile_data":{"velocity":1,"max_speed":4},
                     "guidance_data":{"guidance_type":"%s","guidance_target_distance_range":"[[0,120]]",
                     "max_guidance_angle":60,"recognition_lock_threshold":0.65,"recognition_hold_ticks":12,
                     "allow_missile_view":true,"enable_inertial_guidance":false}}
                    """.formatted(guidance), RVP_WeaponData.class);
            data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
            data.setWeaponId(ResourceLocation.tryParse("rvp:optical_probe"));
            initFromWeapon(data, RVP_EnumWeaponKind.MISSILE, carrier, null, new Vec3(0,9,0),
                    new AimRot(0, 0), new Vec3(0,0,1));
        }
        private void guide(int tick) {
            tickCount = tick;
            ((RVP_ProjectileSimulationLevel) level()).observeTick(tick);
            super.tickGuidance();
        }
    }
}
