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
import org.ywzj.rvp.countermeasure.RVP_EnumCountermeasureType;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.weapon.core.RVP_ProjectileChunkLoadingPolicy;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawnContext;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawner;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;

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
