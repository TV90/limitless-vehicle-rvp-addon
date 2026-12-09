package org.ywzj.rvp.gametest;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.countermeasure.RVP_CountermeasureDecoyData;
import org.ywzj.rvp.countermeasure.RVP_CountermeasureState;
import org.ywzj.rvp.countermeasure.RVP_DecoyEntity;
import org.ywzj.rvp.countermeasure.RVP_EnumCountermeasureType;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.guidance.RVP_GuidancePhase;
import org.ywzj.rvp.guidance.RVP_GuidanceRuntimeGeometry;
import org.ywzj.rvp.util.RVP_AimPointResolver;
import org.ywzj.rvp.weapon.core.RVP_ProjectileChunkLoadingPolicy;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawnContext;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawner;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 在真实世界的连续飞行刻核对末段搜索、接管与接管通知。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_GuidanceGameTests {
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void terminalSearchHandsOffOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var shooter = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "rvp_guidance")) {
            /** 发射者实际收到的本弹雷达捕获提示总数。 */
            int captures;

            @Override
            public void displayClientMessage(Component message, boolean actionBar) {
                if (actionBar && Component.translatable("message.ywzj_rvp.seeker_captured_radar").equals(message)) {
                    captures++;
                }
            }
        };
        // 用生产配置解析器构造逐刻输入：第一刻开始搜索，第二刻才到扫描间隔。
        var data = GsonUtil.GSON.fromJson("""
                {"type":"rvp:missile","life":20,"projectile_data":{"velocity":1},
                 "guidance_data":{"guidance_type":"GPS","max_guidance_angle":80,
                  "terminal_guidance":{"guidance_type":"ARH","guidance_start_tick":1,"scan_interval_tick":2,
                   "max_lock_angle":90,"max_guidance_angle":80,"guidance_target_distance_range":"[[0,32]]"}}}
                """, RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        // 同一测试维度可以有跟踪玩家，本体生成包需要实际武器 ID。
        data.setWeaponId(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("rvp", "gametest_handoff"));
        Vec3 start = helper.absoluteVec(new Vec3(1.5, 8, 1.5));
        Vec3 gpsPoint = start.add(2, 0, 20);
        // 正常发射入口负责选注册类型、写 GPS 初值、入世和预热区块；场景仅提供操作手与游戏坐标。
        var result = RVP_ProjectileSpawner.spawn(new RVP_ProjectileSpawnContext(
                level, data, RVP_EnumWeaponKind.MISSILE, null, null, null, null, shooter, start,
                new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, 1), null, gpsPoint,
                false, false, null, RVP_ProjectileChunkLoadingPolicy.DEFAULT));
        var missile = result.projectile();
        helper.assertTrue(result.spawned() && missile.getType() == RVP_Entities.RVP_MISSILE.get(),
                "注册弹体未成功加入世界：" + result.status());
        // 放置静止箔条供实际末段源搜索；测试不写入弹体的捕获标志或实体目标。
        var target = helper.spawn(RVP_Entities.RVP_DECOY.get(), 1, 8, 13);
        target.initDecoy(RVP_EnumCountermeasureType.CHAFF,
                GsonUtil.GSON.fromJson("{\"gravity\":0}", RVP_CountermeasureDecoyData.class));
        target.setPos(start.add(0, 0, 12));

        helper.startSequence()
                // 等区块就绪后的首个飞行刻。实体刚加入世界时，年龄已增加也可能仍在等待区块。
                .thenWaitUntil(() -> helper.assertTrue(missile.getFlightTickCount() >= 1, "尚未进入首个飞行刻"))
                .thenExecute(() -> {
                    // 第一刻没有实体目标，正向横速证明主段仍按偏向一侧的 GPS 点操纵。
                    assertHandoffTick(helper, missile, 1, null, gpsPoint, shooter.captures);
                    helper.assertTrue(missile.getDeltaMovement().x > 0, "等待捕获时未转向主段 GPS 点");
                })
                .thenExecuteAfter(1, () -> {
                    // 第二刻应首次捕获；随后移动同一目标，供下一刻验证跟踪仍生效。
                    assertHandoffTick(helper, missile, 2, target, target.getBoundingBox().getCenter(), shooter.captures);
                    target.setPos(target.position().add(0, 0, 1));
                })
                // 第三刻使用同一目标的新坐标；连续观察两刻可以覆盖按实体偶数刻发送的本体雷达告警入口。
                .thenExecuteAfter(1, () ->
                        assertHandoffTick(helper, missile, 3, target, target.getBoundingBox().getCenter(), shooter.captures))
                .thenExecuteAfter(1, () -> {
                    assertHandoffTick(helper, missile, 4, target, target.getBoundingBox().getCenter(), shooter.captures);
                    missile.discard();
                    target.discard();
                })
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "rvp_terminal_search_half_angle")
    public static void narrowTerminalSearchAllowsWideInfraredTracking(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var shooter = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "rvp_ir_scan_angle"));
        var data = GsonUtil.GSON.fromJson("""
                {"type":"rvp:missile","life":20,"projectile_data":{"velocity":0.15},
                 "guidance_data":{"guidance_type":"IR",
                  "terminal_guidance":{"guidance_type":"IR","guidance_start_tick":1,"scan_interval_tick":1,
                   "max_lock_angle":270,"max_guidance_angle":135,"seeker_search_half_angle":30,
                   "guidance_target_distance_range":"[[0,32]]"}}}
                """, RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        data.setWeaponId(RVP_MOD.modLocation("gametest_terminal_search_half_angle"));
        var terminal = data.resolveActiveGuidanceConfig(RVP_GuidancePhase.TERMINAL);
        // 在独立高空放置真实靶车，排除其它场景的遮挡并预热弹体路径。
        Vec3 anchor = helper.absoluteVec(new Vec3(1.5, 0, 1.5));
        Vec3 origin = new Vec3(anchor.x, level.getMaxBuildHeight() - 20, anchor.z);
        Vec3 outsideSearch = origin.add(8, 0, 8);
        var target = RVP_MissileAlertGameTests.spawnTargetVehicle(level, outsideSearch);
        var shot = RVP_ProjectileSpawner.spawn(new RVP_ProjectileSpawnContext(
                level, data, RVP_EnumWeaponKind.MISSILE, null, null, null, null, shooter, origin,
                new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, 0.15), null, null,
                false, false, null, RVP_ProjectileChunkLoadingPolicy.DEFAULT));
        helper.assertTrue(shot.spawned(), "末段半角测试导弹未加入世界");
        var missile = shot.projectile();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(missile.getFlightTickCount() >= 1, "等待末段开始搜索"))
                .thenExecute(() -> {
                    helper.assertTrue(missile.isTerminalSeekerHandoffPending() && missile.getTargetEntity() == null,
                            "捕获了 30 度半角外的目标");
                    // 同一目标仍处于 135 度跟踪包线内；移入搜索锥后允许第一次捕获。
                    helper.assertTrue(RVP_GuidanceRuntimeGeometry.passesTrackLimits(missile, target, terminal),
                            "搜索半角外的测试靶必须处于持续跟踪包线内");
                    moveInfraredTarget(target, origin.add(0, 0, 8));
                })
                .thenExecuteAfter(1, () -> {
                    helper.assertTrue(missile.hasTerminalSeekerCaptured() && missile.getTargetEntity() == target,
                            "未捕获移动到搜索锥内的目标");
                    moveInfraredTarget(target, outsideSearch);
                    helper.assertTrue(!RVP_GuidanceRuntimeGeometry.passesAcquireLimits(missile, target, terminal),
                            "移回锥外的目标仍通过了 30 度捕获门");
                })
                .thenExecuteAfter(1, () -> {
                    helper.assertTrue(missile.getTargetEntity() == target
                                    && infraredPoint(missile, target).equals(missile.getTargetPos())
                                    && missile.getDeltaMovement().x > 0.0,
                            "已捕获目标越过搜索半角后未保持跟踪和转向");
                    missile.discard();
                    target.discard();
                })
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 140, batch = "rvp_infrared_flare_shutdown")
    public static void flareShutdownKeepsThePointUntilInfraredReacquisition(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var shooter = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "rvp_infrared_test"));
        var data = GsonUtil.GSON.fromJson("""
                {"type":"rvp:missile","life":100,"projectile_data":{"velocity":0.15},
                 "guidance_data":{"guidance_type":"IR","max_guidance_angle":135,
                  "guidance_target_distance_range":"[[0,64]]",
                  "interference_data":{"seeker_shut_off_time":10,"seeker_jam_limit":1},
                  "terminal_guidance":{"guidance_type":"IR","guidance_start_tick":3,"scan_interval_tick":3,
                   "max_lock_angle":270,"max_guidance_angle":135,"guidance_target_distance_range":"[[0,64]]"}}}
                """, RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        data.setWeaponId(RVP_MOD.modLocation("gametest_infrared_flare_shutdown"));
        // 使用独立高空，避开其他 GameTest 的光学遮挡样本。
        Vec3 anchor = helper.absoluteVec(new Vec3(1.5, 0, 1.5));
        Vec3 origin = new Vec3(anchor.x, level.getMaxBuildHeight() - 20, anchor.z);
        var target = RVP_MissileAlertGameTests.spawnTargetVehicle(level, origin.add(1, 0, 12));
        var shot = RVP_ProjectileSpawner.spawn(new RVP_ProjectileSpawnContext(
                level, data, RVP_EnumWeaponKind.MISSILE, null, null, null, null, shooter, origin,
                new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, 0.15), target, null,
                false, false, null, RVP_ProjectileChunkLoadingPolicy.DEFAULT));
        helper.assertTrue(shot.spawned(), "测试导弹未加入世界：" + shot.status());
        var missile = shot.projectile();
        Vec3 firstPosition = origin.add(3, 0, 12);
        Vec3 firstPoint = firstPosition.add(infraredPoint(missile, target).subtract(target.position()));
        Vec3 secondPosition = origin.add(-3, 0, 13);
        Vec3 secondPoint = secondPosition.add(infraredPoint(missile, target).subtract(target.position()));
        RVP_DecoyEntity[] flares = new RVP_DecoyEntity[2];

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(missile.getFlightTickCount() >= 2,
                        "等待进入末段，实体刻=" + missile.tickCount + "，区块等待=" + missile.isWaitingForChunk()
                                + "，移除原因=" + missile.getRemovalReason() + "，弹体坐标=" + missile.position()))
                .thenExecute(() -> {
                    // 末段首次试探前移动真目标并抛撒热焰弹，冻结点必须取这一刻的新位置。
                    moveInfraredTarget(target, firstPosition);
                    flares[0] = spawnFlare(level, target, firstPosition.add(0, 0, -2));
                    flares[1] = spawnFlare(level, target, firstPosition.add(1, 0, -2));
                    var config = data.resolveActiveGuidanceConfig(RVP_GuidancePhase.TERMINAL);
                    helper.assertTrue(RVP_CountermeasureState.isOpticalTargetVisible(missile, target),
                            "测试靶被遮挡，弹体=" + missile.position() + "，目标=" + target.position());
                    helper.assertTrue(config.seekerJamLimit() == 1 && !config.ignoreFlares()
                            && missile.usesInfraredFlareShutdown(), "测试弹的热焰弹干扰配置无效");
                    LogUtils.getLogger().info("flareShutdown sample src={} target={} age={} {}",
                            missile.position(), target.position(), missile.getFlightTickCount(),
                            RVP_CountermeasureState.debugNearestDecoyString(missile, target,
                                    RVP_EnumCountermeasureType.FLARE, config));
                })
                .thenExecuteAfter(1, () -> {
                    assertFlarePoint(helper, missile, 3, infraredPoint(missile, target), true);
                    helper.assertTrue(!missile.hasTerminalSeekerCaptured(), "初次被干扰也算成了末段捕获");
                    // 真实目标继续机动，初次捕获试探的旧锁不能重新更新坐标。
                    moveInfraredTarget(target, secondPosition);
                })
                .thenExecuteAfter(9, () -> {
                    assertFlarePoint(helper, missile, 12, firstPoint, true);
                    flares[0].discard();
                    flares[1].discard();
                })
                .thenExecuteAfter(1, () -> assertFlarePoint(helper, missile, 13, firstPoint, false))
                .thenExecuteAfter(2, () -> {
                    // 第 3 刻看到的热焰弹尚在 20 刻窗口内，关闭期必须清空这批计数才能在第 15 刻捕获。
                    assertInfraredReacquired(helper, missile, target, 15);
                    flares[0] = spawnFlare(level, target, secondPosition.add(0, 0, -2));
                    flares[1] = spawnFlare(level, target, secondPosition.add(1, 0, -2));
                })
                .thenExecuteAfter(1, () -> {
                    assertFlarePoint(helper, missile, 16, secondPoint, true);
                    moveInfraredTarget(target, origin.add(1, 0, 13));
                })
                .thenExecuteAfter(11, () -> {
                    // 新抛的热焰弹仍在视场内，睁眼可再次闭眼并沿用第 16 刻的坐标。
                    assertFlarePoint(helper, missile, 27, secondPoint, true);
                    flares[0].discard();
                    flares[1].discard();
                })
                .thenExecuteAfter(12, () -> {
                    assertInfraredReacquired(helper, missile, target, 39);
                    missile.discard();
                    target.discard();
                })
                .thenSucceed();
    }

    /** 只有通过捕获门的真实目标才能恢复实时瞄准。 */
    private static void assertInfraredReacquired(GameTestHelper helper, RVP_BaseBullet missile, Entity target, int tick) {
        helper.assertTrue(missile.getFlightTickCount() == tick, "复捕验证刻错误，预期刻=" + tick);
        helper.assertTrue(missile.hasTerminalSeekerCaptured() && missile.getTargetEntity() == target
                        && !missile.isInfraredFlareReacquiring() && !missile.isSeekerShutOff(),
                "旧干扰记忆仍在阻挡真实目标复捕，刻=" + tick);
        helper.assertTrue(infraredPoint(missile, target).equals(missile.getTargetPos()),
                "复捕后未恢复真目标的实时坐标，刻=" + tick);
    }

    /** 移动测试载具，同时更新其独立的服务端结构盒中心。 */
    private static void moveInfraredTarget(AbstractVehicle target, Vec3 position) {
        target.setPos(position);
        target.getMainCubeOBB().obb().setCenter(position.toVector3f());
    }

    /** 读取与真实弹体相同的固定抽样红外 OBB 瞄准点。 */
    private static Vec3 infraredPoint(RVP_BaseBullet missile, Entity target) {
        return RVP_AimPointResolver.resolveIrLockPoint(target, RVP_AimPointResolver.lockSeed(missile.getId(), target));
    }

    /** 创建真实世界的静止热焰弹，并设置来源载具供归属判定。 */
    private static RVP_DecoyEntity spawnFlare(ServerLevel level, AbstractVehicle source, Vec3 position) {
        var flare = new RVP_DecoyEntity(RVP_Entities.RVP_DECOY.get(), level);
        flare.initDecoy(RVP_EnumCountermeasureType.FLARE,
                GsonUtil.GSON.fromJson("{\"gravity\":0}", RVP_CountermeasureDecoyData.class));
        flare.setSourceVehicle(source);
        flare.setPos(position);
        level.addFreshEntity(flare);
        return flare;
    }

    /** 检查实际飞行时钟、脱锁状态和本刻用于制导的世界坐标。 */
    private static void assertFlarePoint(GameTestHelper helper, RVP_BaseBullet missile, int tick,
                                         Vec3 point, boolean shutOff) {
        helper.assertTrue(missile.getFlightTickCount() == tick && missile.isSeekerShutOff() == shutOff,
                "闭眼时序错误，预期刻=" + tick + "，实际刻=" + missile.getFlightTickCount()
                        + "，阶段=" + missile.getGuidancePhaseState().phase() + "，关闭=" + missile.isSeekerShutOff()
                        + "，目标=" + missile.getTargetEntity());
        helper.assertTrue(missile.isInfraredFlareReacquiring() && missile.getTargetEntity() == null,
                "闭眼或搜索失败期间仍有实体跟踪目标，刻=" + tick);
        helper.assertTrue(point.equals(missile.getLastGuidancePos()) && point.equals(missile.getTargetPos()),
                "制导未使用脱锁时的固定点，刻=" + tick + "，预期=" + point + "，实际=" + missile.getTargetPos());
    }

    /** 从世界里的同一枚实体读取当前阶段、本刻选用的源、捕获标志、真实目标与通知次数。 */
    private static void assertHandoffTick(GameTestHelper helper, RVP_BaseBullet missile, int tick,
                                          Entity target, Vec3 point, int notices) {
        boolean captured = target != null;
        // 记录本次运行的实际值，使独立服务端日志能定位到具体用例、实体和世界刻。
        var phase = missile.getGuidancePhaseState().phase();
        var source = missile.getActiveSourceType();
        var actualTarget = missile.getTargetEntity();
        LogUtils.getLogger().info("terminalSearchHandsOffOnce missile={} worldTick={} entityTick={} flightTick={} phase={} source={} "
                        + "captured={} target={} point={} notices={}", missile.getUUID(), helper.getLevel().getGameTime(),
                missile.tickCount, missile.getFlightTickCount(), phase, source, missile.hasTerminalSeekerCaptured(),
                actualTarget == null ? null : actualTarget.getUUID(), missile.getTargetPos(), notices);
        // 核对游戏飞行时钟和实际执行源，并用当前目标点验证这枚弹仍在响应该源。
        helper.assertTrue(helper.getLevel().getEntity(missile.getUUID()) == missile, "测试弹体已离开世界");
        helper.assertTrue(missile.getFlightTickCount() == tick, "飞行时钟未推进至 " + tick);
        helper.assertTrue(missile.getGuidancePhaseState().isTerminal(), "未进入末段搜索");
        helper.assertTrue(missile.isTerminalSeekerHandoffPending() == !captured, "等待接管状态错误");
        helper.assertTrue(missile.hasTerminalSeekerCaptured() == captured, "末段捕获标志错误");
        helper.assertTrue(missile.isAutonomousSeekerOn() == captured && missile.hasAutonomousSeekerCatch() == captured,
                "主动导引头开机或捕获状态错误");
        helper.assertTrue(source == (captured ? RVP_EnumGuidanceType.ARH : RVP_EnumGuidanceType.GPS), "制导源错误");
        helper.assertTrue(actualTarget == target && point.equals(missile.getTargetPos()), "实体目标或目标点错误");
        helper.assertTrue(notices == (captured ? 1 : 0), "雷达捕获通知次数错误");
    }
}
