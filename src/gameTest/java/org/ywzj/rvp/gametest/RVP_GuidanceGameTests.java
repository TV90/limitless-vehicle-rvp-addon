package org.ywzj.rvp.gametest;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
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
import org.ywzj.rvp.entity.projectile.RVP_ProjectileMotion;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.guidance.RVP_GuidancePhase;
import org.ywzj.rvp.guidance.RVP_GuidanceRuntimeController;
import org.ywzj.rvp.guidance.RVP_GuidanceModelResolver;
import org.ywzj.rvp.guidance.RVP_GuidanceRuntimeGeometry;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AttackAngleModel;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AttackAngleState;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_ProportionalNavigationMath;
import org.ywzj.rvp.util.RVP_AimPointResolver;
import org.ywzj.rvp.weapon.core.RVP_ProjectileChunkLoadingPolicy;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawnContext;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawner;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.physics.PhysicsEngine;

/** 在真实世界的连续飞行刻核对制导接管与攻角导弹的阶段限转。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_GuidanceGameTests {
    /** 真实主动雷达捕获需保留原高抛点，并在固定窗口内收回高度、接管至 PPN。 */
    @GameTest(template = "empty", batch = "rvp_guidance_laws", timeoutTicks = 60)
    public static void capturedSeekerFinishesPPNHandover(GameTestHelper helper) {
        Vec3 start = guidanceStart(helper);
        Cow target = spawnGuidanceTarget(helper, start.add(4, 0, 24));
        var missile = spawnGuidanceMissile(helper, target, """
                {"type":"rvp:missile","life":40,
                 "projectile_data":{"velocity":0.2,"has_rocket_engine":false,"gravity":0,
                   "turning_factor":{"[[0,inf]]":1}},
                 "guidance_data":{"guidance_type":"ARH","predict_target_pos":true,"predict_target_pos_start_tick":0,
                    "ppn_lead_feedforward_ticks":2,"loft_height_above_target":8,"loft_end_distance":1,"loft_blend_distance":1,
                    "scan_interval_tick":1,"active_radar_activation_range":1000,
                   "max_lock_angle":180,"max_guidance_angle":180}}
                """);
        Vec3 incoming = new Vec3(0, 0, 0.2);
        // 调用纯 PPN 与球面请求混合，固定每刻几何，只让真实服务端的接管时钟推进。
        Vec3 ppn = RVP_ProportionalNavigationMath.solve(start, incoming,
                target.getBoundingBox().getCenter(), Vec3.ZERO, 3).requestedVelocity();
        Vec3 toTarget = target.getBoundingBox().getCenter().subtract(start);
        Vec3 lead = toTarget.add(0, 8, 0).normalize().scale(0.2);
        Vec3 halfLead = toTarget.add(0, 4, 0).normalize().scale(0.2);
        Vec3 halfway = RVP_ProportionalNavigationMath.blendDirectionRequest(incoming, ppn, halfLead, 0.5);
        Runnable reset = () -> {
            missile.setPos(start);
            missile.setDeltaMovement(incoming);
            // 调用正式姿态入口，避免上一刻完整转向改变下一刻的测试几何。
            missile.setAttackAngleState(new RVP_AttackAngleState(0, 0, 0, 0));
        };
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(missile.getFlightTickCount() >= 1, "等待首次实际飞行"))
                .thenExecute(() -> {
                    // 捕获标志必须由正常导引头生成，测试不手动标记捕获。
                    helper.assertTrue(missile.hasAutonomousSeekerCatch() && missile.getTargetEntity() == target,
                            "主动雷达未实际捕获指定目标");
                    helper.assertTrue(missile.getDeltaMovement().distanceTo(lead) < 1.0E-6, "捕获首刻未保留高抛 PIP 请求");
                    reset.run();
                })
                .thenExecuteAfter(1, () -> {
                    helper.assertTrue(missile.getDeltaMovement().distanceTo(halfway) < 1.0E-6, "接管中点的高抛高度或权重错误");
                    reset.run();
                })
                .thenExecuteAfter(1, () -> {
                    helper.assertTrue(missile.getDeltaMovement().distanceTo(ppn) < 1.0E-6,
                            "远距目标在接管窗口结束后仍使用 PIP");
                    missile.discard();
                    target.discard();
                })
                .thenSucceed();
    }

    /** 真实服务端跨过一级燃尽后，等待中的二脉冲不得让 IR 退回纯追踪，也不得提前点火。 */
    @GameTest(template = "empty", batch = "rvp_guidance_laws", timeoutTicks = 60)
    public static void secondPulseWaitKeepsPPNGuidance(GameTestHelper helper) {
        Vec3 start = guidanceStart(helper);
        Cow target = spawnGuidanceTarget(helper, start.add(4, 0, 24));
        var missile = spawnGuidanceMissile(helper, target, """
                {"type":"rvp:missile","life":40,
                 "projectile_data":{"velocity":0.2,"has_rocket_engine":true,"mass":1,"thrust":0.01,
                   "motor_burn_time":1,"drag_coefficient":0,"gravity":0,"turning_factor":{"[[0,inf]]":1},
                   "second_pulse":true,"second_pulse_thrust":0.1,"second_pulse_burn_time":2,
                   "second_pulse_trigger_distance":1},
                 "guidance_data":{"guidance_type":"IR","guidance_tick_range":"[[5,inf]]",
                   "predict_target_pos":true,"predict_target_pos_start_tick":0,"ppn_lead_feedforward_ticks":0,
                   "max_guidance_angle":180}}
                """);
        Vec3 incoming = new Vec3(0, 0, 0.2);
        // 调用解析 PPN 给出等待刻的可区分期望；纯追踪会产生远大于它的侧向分量。
        Vec3 expected = RVP_ProportionalNavigationMath.solve(start, incoming,
                target.getBoundingBox().getCenter(), Vec3.ZERO, 3).requestedVelocity();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(missile.getFlightTickCount() >= 4,
                        "等待一级燃尽，刻=" + missile.getFlightTickCount() + "，移除=" + missile.getRemovalReason()))
                .thenExecute(() -> {
                    helper.assertTrue(!RVP_ProjectileMotion.resolvePIPMotorState(missile).burning()
                            && missile.getSecondPulseStartTick() < 0, "未进入真实二脉冲等待期");
                    missile.setPos(start);
                    missile.setDeltaMovement(incoming);
                    missile.setAttackAngleState(new RVP_AttackAngleState(0, 0, 0, 0));
                })
                .thenExecuteAfter(1, () -> {
                    helper.assertTrue(missile.getFlightTickCount() == 5 && missile.getTargetEntity() == target,
                            "等待刻未实际跟踪目标");
                    helper.assertTrue(!missile.hasSmokeBreakLock() && !missile.isJammedByDecoy(),
                            "等待制导场景受到遮挡或其它反制影响");
                    helper.assertTrue(missile.getDeltaMovement().distanceTo(expected) < 1.0E-6,
                            "二脉冲等待期未执行 PPN：" + missile.getDeltaMovement());
                    helper.assertTrue(missile.getSecondPulseStartTick() < 0
                            && !RVP_ProjectileMotion.resolvePIPMotorState(missile).burning(), "制导提前触发二脉冲");
                    missile.discard();
                    target.discard();
                })
                .thenSucceed();
    }

    /** 在真实世界的 IR 源和执行器上验证弹轴视场，正反两例防止角度门被直接绕过。 */
    @GameTest(template = "empty", batch = "rvp_guidance_laws", timeoutTicks = 60)
    public static void seekerTrackAngleFollowsBody(GameTestHelper helper) {
        Vec3 start = guidanceStart(helper);
        Vec3 offset = new Vec3(24 * Math.sin(Math.toRadians(70)), 0, 24 * Math.cos(Math.toRadians(70)));
        Cow target = spawnGuidanceTarget(helper, start.add(offset));
        var missile = spawnGuidanceMissile(helper, target, """
                {"type":"rvp:missile","life":40,
                 "projectile_data":{"velocity":0.2,"has_rocket_engine":false,"gravity":0,
                   "rvp_aero_steering":true,"rvp_attack_angle_limit_deg":60,"rvp_maxg":10,"rvp_ref_speed":0},
                 "guidance_data":{"guidance_type":"IR","predict_target_pos":true,"predict_target_pos_start_tick":0,
                   "ppn_lead_feedforward_ticks":0,"max_guidance_angle":60}}
                """);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(missile.getFlightTickCount() >= 1, "等待真实实体进入飞行"))
                .thenExecute(() -> {
                    missile.setPos(start);
                    missile.setDeltaMovement(0, 0, 0.2);
                    missile.setAttackAngleState(new RVP_AttackAngleState(0, -30, 0, 0));
                    // 调用正式单刻准备与控制器，实际 IR 源仍执行归属、包络和反制检查。
                    missile.prepareKinematicGuidanceTick();
                    var active = RVP_GuidanceModelResolver.resolveActive(missile.getRvpData(), missile.getGuidancePhaseState().phase());
                    helper.assertTrue(RVP_GuidanceRuntimeGeometry.passesTrackLimits(missile, target, active),
                            "机头内 40 度的目标被速度轴拒绝");
                    helper.assertTrue(RVP_GuidanceRuntimeController.tick(missile), "实际 IR 执行器未采用弹轴跟踪门");
                    target.setPos(start.add(0, -target.getBbHeight() / 2.0, 24));
                    missile.setDeltaMovement(0, 0, 0.2);
                    missile.setAttackAngleState(new RVP_AttackAngleState(0, -70, 0, 0));
                    missile.prepareKinematicGuidanceTick();
                    helper.assertTrue(!RVP_GuidanceRuntimeGeometry.passesTrackLimits(missile, target, active),
                            "机头外 70 度的目标因速度朝前而被放行");
                    helper.assertTrue(!missile.hasSmokeBreakLock() && !missile.isJammedByDecoy(),
                            "弹轴视场场景受到遮挡或其它反制影响");
                    helper.assertTrue(!RVP_GuidanceRuntimeController.tick(missile), "实际角度门错误放行机头视场外目标");
                    missile.discard();
                    target.discard();
                })
                .thenSucceed();
    }

    /** 只冻结测试目标的 AI 与外力；目标仍通过真实世界实体索引参与导引头查询。 */
    private static Cow spawnGuidanceTarget(GameTestHelper helper, Vec3 center) {
        Cow target = helper.spawn(EntityType.COW, 1, 1, 1);
        target.setNoAi(true);
        target.setNoGravity(true);
        target.setPos(center.add(0, -target.getBbHeight() / 2.0, 0));
        return target;
    }

    /** 测试结构可能位于地下；按绝对建造高度布置空中场景，避开模板之外的自然地形。 */
    private static Vec3 guidanceStart(GameTestHelper helper) {
        Vec3 origin = helper.absoluteVec(new Vec3(1.5, 0, 1.5));
        return new Vec3(origin.x, helper.getLevel().getMaxBuildHeight() - 16, origin.z);
    }

    /** 复用正常解析与发射入口，目标锁定和自主捕获由生产代码处理。 */
    private static RVP_BaseBullet spawnGuidanceMissile(GameTestHelper helper, Entity target, String json) {
        var data = GsonUtil.GSON.fromJson(json, RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        data.setWeaponId(ResourceLocation.fromNamespaceAndPath("rvp", "gametest_guidance_law"));
        var level = helper.getLevel();
        var owner = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "rvp_guidance_law"));
        var result = RVP_ProjectileSpawner.spawn(new RVP_ProjectileSpawnContext(level, data,
                RVP_EnumWeaponKind.MISSILE, null, null, null, null, owner,
                guidanceStart(helper), new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, 0.2),
                target, null, false, false, null, RVP_ProjectileChunkLoadingPolicy.DEFAULT));
        helper.assertTrue(result.spawned(), "制导测试导弹未入世：" + result.status());
        var hit = level.clip(new net.minecraft.world.level.ClipContext(result.projectile().position(),
                target.getBoundingBox().getCenter(), net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, result.projectile()));
        helper.assertTrue(hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS,
                "制导场景的弹目视线被地形遮挡：" + level.getBlockState(hit.getBlockPos()));
        return result.projectile();
    }

    /** 冷发射解锁才开始限角，短一级燃尽立即释放，二脉冲首刻仍受合计 G 限制。 */
    @GameTest(template = "empty", timeoutTicks = 60)
    public static void poweredAttackAngleLimitFollowsMotorPhases(GameTestHelper helper) {
        // 调用当前配置解析器，以短燃烧和零外力隔离各刻的转向预算。
        var data = GsonUtil.GSON.fromJson("""
                {"type":"rvp:missile","life":40,
                 "projectile_data":{"velocity":0.2,"has_rocket_engine":true,"mass":1,"thrust":0.2,"motor_burn_time":1,
                   "second_pulse":true,"second_pulse_trigger_speed":0.15,"second_pulse_thrust":1,
                   "second_pulse_burn_time":0.5,"drag_coefficient":0,"gravity":0,"rvp_induced_drag":0,
                   "rvp_aero_steering":true,"rvp_attack_angle_limit_deg":60,"rvp_maxg":10,"rvp_ref_speed":0},
                 "guidance_data":{"guidance_type":"GPS","guidance_tick_range":"[[100,inf]]"}}
                """, RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        data.setWeaponId(ResourceLocation.fromNamespaceAndPath("rvp", "gametest_powered_turn"));
        var level = helper.getLevel();
        Vec3 start = helper.absoluteVec(new Vec3(1.5, 8, 1.5));
        Vec3 incoming = new Vec3(0, 0, 0.2);
        var body = new RVP_AttackAngleState(0, -40, 0, 0);
        // 调用正常生成入口入世，再用现有运动快照入口设置确定的冷发射时序。
        var owner = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "rvp_turn_limit"));
        var result = RVP_ProjectileSpawner.spawn(new RVP_ProjectileSpawnContext(
                level, data, RVP_EnumWeaponKind.MISSILE, null, null, null, null, owner, start,
                new RVP_BaseBullet.AimRot(0, -40), incoming, null, null, false, false, null,
                RVP_ProjectileChunkLoadingPolicy.DEFAULT));
        helper.assertTrue(result.spawned(), "测试导弹未入世");
        var missile = result.projectile();
        missile.restoreVirtualMidcourseKinematics(missile.createVirtualMidcourseKinematics(), 2);
        Runnable reset = () -> {
            // 每个关键刻回到同一初态，隔离前一阶段的轨迹以及相邻试验结构。
            missile.setPos(start);
            missile.setDeltaMovement(incoming);
            missile.setAttackAngleState(body);
        };
        reset.run();
        // 用原气动预算构造同初态的滑翔期望，复用攻角求解而不经过实体限角入口。
        var normalLimits = data.getProjectileData().resolveAeroSteeringLimits(0.2, start.y, 0.5F);
        Vec3 glide = RVP_AttackAngleModel.solve(incoming, body, incoming, normalLimits, 1.0).velocity();

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(missile.getFlightTickCount() >= 1,
                        "等待冷发射锁定刻，实体状态=" + missile.getRemovalReason()))
                .thenExecute(() -> {
                    // 读取推进快照和实际速度，按实际点火刻验证冷发射锁定。
                    helper.assertTrue(!RVP_ProjectileMotion.resolvePIPMotorState(missile).burning()
                            && incoming.equals(missile.getDeltaMovement()),
                            "冷发射锁定时速度改变：" + missile.getDeltaMovement());
                })
                .thenExecuteAfter(1, () -> {
                    // 同初态下点火首刻应发生受限的转向，一级末刻再以同样输入验证边界。
                    assertLaunchTurn(helper, missile, 2);
                    reset.run();
                })
                .thenExecuteAfter(1, () -> {
                    assertLaunchTurn(helper, missile, 3);
                    reset.run();
                })
                .thenExecuteAfter(1, () -> {
                    // 先对照等待刻的原气动速度，再降到二脉冲的实际速度阈值以下。
                    helper.assertTrue(missile.isAlive(), "等待滑翔时实体已移出世界：" + missile.getRemovalReason());
                    helper.assertTrue(!RVP_ProjectileMotion.resolvePIPMotorState(missile).burning()
                            && missile.getSecondPulseStartTick() < 0
                            && missile.getDeltaMovement().distanceTo(glide) < 1.0E-8, "等待滑翔仍带离架限角");
                    reset.run();
                    missile.setDeltaMovement(incoming.scale(0.5));
                })
                .thenWaitUntil(() -> helper.assertTrue(missile.getFlightTickCount() >= 5,
                        "等待二脉冲检测刻，飞行刻=" + missile.getFlightTickCount()
                        + "，移出原因=" + missile.getRemovalReason() + "，等待区块=" + missile.isWaitingForChunk()))
                .thenExecute(() -> {
                    // 读取实际触发的二脉冲第一刻，验证它仍限 G 且不重启离架限角。
                    Vec3 velocity = missile.getDeltaMovement();
                    helper.assertTrue(missile.getSecondPulseStartTick() == missile.getFlightTickCount()
                            && missile.isSecondMotorPulseBurningNow(), "本刻未实际触发二脉冲，飞行刻="
                            + missile.getFlightTickCount() + "，二脉冲点火刻=" + missile.getSecondPulseStartTick());
                    helper.assertTrue(velocity.x > glide.x && velocity.x <= 10 * PhysicsEngine.G + 1.0E-8,
                            "二脉冲首刻侧向速度超限：" + velocity);
                    reset.run();
                })
                .thenExecuteAfter(1, () -> {
                    // 核对最终燃尽后原模型的同输入结果，确保两次点火的临时预算都已清除。
                    helper.assertTrue(!RVP_ProjectileMotion.resolvePIPMotorState(missile).burning()
                            && missile.getDeltaMovement().distanceTo(glide) < 1.0E-8, "最终滑翔与原气动结果不同");
                    missile.discard();
                })
                .thenSucceed();
    }

    /** 读取实际飞行刻和运动速度，检查一级动力段的低速航迹角而非机头角。 */
    private static void assertLaunchTurn(GameTestHelper helper, RVP_BaseBullet missile, int tick) {
        Vec3 velocity = missile.getDeltaMovement();
        double turn = Math.toDegrees(Math.atan2(velocity.x, velocity.z));
        // 调用本项目推进快照，冷发射点火边界与运动结算一致。
        helper.assertTrue(missile.getFlightTickCount() == tick
                && RVP_ProjectileMotion.resolvePIPMotorState(missile).burning()
                && turn > 1.0 && turn <= RVP_ProjectileMotion.LAUNCH_TURN_LIMIT_DEG + 1.0E-8, "一级离架转向错误：" + turn);
    }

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
        // 仅隔离测试箔条受到的流体推动，防止大判定盒接触水流后在采样和断言之间漂移。
        var target = new RVP_DecoyEntity(RVP_Entities.RVP_DECOY.get(), level) {
            @Override
            public boolean isPushedByFluid() {
                return false;
            }
        };
        // 初始化零重力箔条，仍由末段搜索自行捕获目标。
        target.initDecoy(RVP_EnumCountermeasureType.CHAFF,
                GsonUtil.GSON.fromJson("{\"gravity\":0}", RVP_CountermeasureDecoyData.class));
        target.setPos(start.add(0, 0, 12));
        helper.assertTrue(level.addFreshEntity(target), "测试箔条未入世");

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
