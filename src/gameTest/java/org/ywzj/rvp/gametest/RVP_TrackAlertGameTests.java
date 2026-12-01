package org.ywzj.rvp.gametest;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.countermeasure.RVP_CountermeasureState;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.server.warn.RVP_LaserWarnService;
import org.ywzj.rvp.weapon.core.RVP_ProjectileChunkLoadingPolicy;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawnContext;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawner;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;

/** 由世界推进真实导弹，分别在玩家连接上核对追踪提示与激光命中提示。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RVP_TrackAlertGameTests {
    @GameTest(template = "empty", batch = "rvp_air_alert", timeoutTicks = 100)
    public static void airCaptureOnSendTick(GameTestHelper helper) {
        trackThroughLoss(helper, RVP_EnumGuidanceType.AIR);
    }

    @GameTest(template = "empty", batch = "rvp_ir_alert", timeoutTicks = 100)
    public static void irStopsOnSmoke(GameTestHelper helper) {
        trackThroughLoss(helper, RVP_EnumGuidanceType.IR);
    }

    @GameTest(template = "empty", batch = "rvp_tv_alert", timeoutTicks = 100)
    public static void tvStopsOnLossOfDesignation(GameTestHelper helper) {
        trackThroughLoss(helper, RVP_EnumGuidanceType.HITL_TV);
    }

    private static void trackThroughLoss(GameTestHelper helper, RVP_EnumGuidanceType type) {
        var level = helper.getLevel();
        // GameTest 模板在负高度，周围仍有自然地形；在世界上界下方留出开阔的视线。
        Vec3 origin = helper.absoluteVec(new Vec3(1.5, 0, 1.5));
        Vec3 start = new Vec3(origin.x, level.getMaxBuildHeight() - 16, origin.z);
        var observer = RVP_MissileAlertGameTests.listen(level, "track_" + type.name(), start.add(4, 0, 0));
        var shooter = helper.spawn(EntityType.ARMOR_STAND, 1, 10, 0);
        shooter.setPos(start.add(-5, 0, -5));
        shooter.setNoGravity(true);
        // 固定测试车与观察者在同一片加载区，使用世界坐标对齐射线和跟踪目标。
        var target = RVP_MissileAlertGameTests.spawnTargetVehicle(level, start.add(0, 0, 12));
        boolean air = type == RVP_EnumGuidanceType.AIR;
        // AIR 在第一发送刻才由父类捕获。IR、HITL_TV 从发射时已有一个存活目标。
        var data = GsonUtil.GSON.fromJson("""
                {"type":"rvp:missile","life":80,"projectile_data":{"velocity":0.25,"block_collision_safe_tick":20},
                 "fuse_data":{"entity_collision_safe_tick":20},
                 "guidance_data":{"guidance_type":"%s","scan_interval_tick":40,"max_lock_angle":180,
                 "max_guidance_angle":180,"guidance_target_distance_range":"[[0,64]]"}}
                """.formatted(type), RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        // 有真实跟踪玩家时，本体生成包与游戏内加载的武器一样需要武器 ID。
        data.setWeaponId(ResourceLocation.fromNamespaceAndPath("rvp", "gametest_track_alert"));
        var result = RVP_ProjectileSpawner.spawn(new RVP_ProjectileSpawnContext(level, data,
                RVP_EnumWeaponKind.MISSILE, null, null, null, null, shooter, start,
                new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, .25), air ? null : target, null,
                false, false, null, RVP_ProjectileChunkLoadingPolicy.DEFAULT));
        helper.assertTrue(result.spawned(), "测试弹发射失败 " + result.status());
        var missile = (RVP_MissileEntity) result.projectile();
        var hit = level.clip(new ClipContext(start, target.getBoundingBox().getCenter(),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, missile));
        helper.assertTrue(RVP_CountermeasureState.isOpticalTargetVisible(missile, target),
                "初始目标视线受阻 " + hit.getBlockPos() + " " + level.getBlockState(hit.getBlockPos()));
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(missile.getFlightTickCount() > 0 && missile.tickCount % 4 == 3,
                        "等待首个有效发送刻的前一刻"))
                .thenExecute(() -> {
                    observer.expect(helper, missile, target);
                    if (air) missile.rvp$setActiveSeekerDesignatedTarget(target);
                    if (type == RVP_EnumGuidanceType.IR) RVP_MissileAlertGameTests.restoreOneWaitedTick(helper, missile);
                })
                .thenExecuteAfter(1, () -> {
                    // 断言本刻结束已经捕获，但通知点在父类制导之前，AIR 此刻仍未发提示。
                    helper.assertTrue(missile.getTargetEntity() == target, "首次发送刻目标有误 " + type
                            + " entityTick=" + missile.tickCount + " alive=" + missile.isAlive()
                            + " missile=" + missile.position() + " target=" + target.position()
                            + " actual=" + missile.getTargetEntity() + " smoke=" + missile.hasSmokeBreakLock());
                    if (air) {
                        helper.assertTrue(missile.hasAutonomousSeekerCatch(), "本刻未捕获 AIR 目标");
                        observer.expect(helper, missile, target);
                    } else {
                        observer.expect(helper, missile, target, type.name());
                    }
                })
                .thenExecuteAfter(3, () -> observer.expect(helper, missile, target))
                .thenExecuteAfter(1, () -> observer.expect(helper, missile, target, type.name()))
                .thenExecuteAfter(3, () -> observer.expect(helper, missile, target))
                .thenExecuteAfter(1, () -> observer.expect(helper, missile, target, type.name()))
                .thenExecuteAfter(3, () -> {
                    observer.expect(helper, missile, target);
                    // 最后一个发送刻前制造失锁输入，跟踪玩家继续留在场景。
                    switch (type) {
                        case AIR -> target.discard();
                        case IR -> missile.markSmokeBreakLock(target.position());
                        case HITL_TV -> missile.clearTarget();
                    }
                })
                .thenExecuteAfter(1, () -> {
                    observer.expect(helper, missile, target);
                    if (air) helper.assertTrue(!missile.hasAutonomousSeekerCatch(), "失去目标后 AIR 仍有锁");
                    missile.discard();
                    target.discard();
                    shooter.discard();
                    observer.close();
                }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_laser_alert")
    public static void laserHitWarnsPassengersEveryTenWorldTicks(GameTestHelper helper) {
        var level = helper.getLevel();
        Vec3 start = helper.absoluteVec(new Vec3(1, 8, 1));
        var source = RVP_MissileAlertGameTests.spawnTargetVehicle(level, start);
        var target = RVP_MissileAlertGameTests.spawnTargetVehicle(level, start.add(0, 0, 8));
        var rider = RVP_MissileAlertGameTests.listen(level, "laser_rider", target.position());
        var observer = RVP_MissileAlertGameTests.listen(level, "laser_observer", start.add(4, 0, 0));
        helper.assertTrue(rider.player().startRiding(target, true), "激光目标乘员未入座");
        // 从激光命中服务入口触发同一对车辆。旁观者跟踪目标，但只由乘员的直接连接收到包。
        Runnable hit = () -> RVP_LaserWarnService.warnLaserHit(source, target);
        helper.startSequence().thenExecute(() -> {
            hit.run();
            rider.expect(helper, source, target, "LASER");
            observer.expect(helper, source, target);
        }).thenExecuteAfter(9, () -> {
            hit.run();
            rider.expect(helper, source, target);
            observer.expect(helper, source, target);
        }).thenExecuteAfter(1, () -> {
            hit.run();
            rider.expect(helper, source, target, "LASER");
            observer.expect(helper, source, target);
            rider.close();
            observer.close();
            source.discard();
            target.discard();
        }).thenSucceed();
    }
}
