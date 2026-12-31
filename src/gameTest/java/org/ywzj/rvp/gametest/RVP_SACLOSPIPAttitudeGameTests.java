package org.ywzj.rvp.gametest;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileMotion;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.guidance.RVP_GuidanceIntent;
import org.ywzj.rvp.guidance.RVP_GuidanceRuntimeController;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AeroSteeringModel;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_BallisticTrajectoryMath;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.vehicle.physics.PhysicsEngine;

/** 真实服务端逐刻验证 SACLOS PIP 姿态；只提供稳定目标观测，不替换控制器、推进或世界运动。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_SACLOSPIPAttitudeGameTests {
    /** 单刻机头变化容许正常捕获瞬态，拒绝已复现的 25°～35° 回摆。 */
    private static final double MAX_BODY_STEP_DEG = 15.0;

    @GameTest(template = "empty", batch = "rvp_saclos_pip_attitude", timeoutTicks = 160)
    public static void stricterWeaponLimitKeepsBodyContinuous(GameTestHelper helper) {
        // 弹体自身限角更严，离架窗口内也要保留。
        verifyPoweredPIP(helper, 2.0, 164);
    }

    @GameTest(template = "empty", batch = "rvp_saclos_pip_attitude", timeoutTicks = 160)
    public static void stricterLaunchLimitKeepsBodyContinuous(GameTestHelper helper) {
        // 离架窗口结束后允许更大转角，高度错开以免相互碰撞。
        verifyPoweredPIP(helper, 3.0, 224);
    }

    private static void verifyPoweredPIP(GameTestHelper helper, double turnLimit, double altitude) {
        // 持续推进覆盖整个观察窗口，让测试只比较离架限角与弹体限角的切换。
        var data = GsonUtil.GSON.fromJson("""
                {"type":"rvp:missile","life":120,
                 "projectile_data":{"velocity":0.5,"has_rocket_engine":true,"mass":20,"fuel_mass":5,
                  "thrust":4,"motor_burn_time":100,"drag_coefficient":0.003,"rvp_induced_drag":0.005,
                  "max_speed":3.5,"rotate_to_motion":true,"turning_factor":{"[[1,inf]]":0.12},
                  "altitude_max_speed_factor":{"[[128,256]]":1.05,"[[256,512]]":1.15},
                  "rvp_aero_steering":true,"rvp_attack_angle_limit_deg":60,"rvp_maxg":22,"rvp_turn_rate_limit":%s},
                 "guidance_data":{"guidance_type":"SACLOS","guidance_tick_range":"[[11,inf]]",
                  "max_guidance_angle":80,"predict_target_pos":true,"enable_inertial_guidance":true,
                  "guidance_target_distance_range":"[[0,1000]]","semi_correction_enabled":true,
                  "semi_correction_stiffness":0.2,"semi_correction_damping":1.5,"semi_correction_wobble":0.01}}
                """.formatted(turnLimit), RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        data.setWeaponId(ResourceLocation.parse("test:pip_probe"));
        Vec3 origin = helper.absoluteVec(new Vec3(1.5, 0, 1.5));
        Vec3 start = new Vec3(origin.x, altitude, origin.z);
        var target = helper.spawn(EntityType.COW, 1, 1, 1);
        target.setNoAi(true);
        target.setNoGravity(true);
        target.setPos(start.add(80, -target.getBbHeight() / 2.0, 500));
        var level = helper.getLevel();
        var owner = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "rvp_pip_attitude"));
        var missile = new ObservedSACLOSMissile(level, data.getWeaponId(), target);
        var aim = new RVP_BaseBullet.AimRot(0, 0);
        // 调用正式初始化与朝向收口，再加入真实世界；生命周期和单刻运动均由服务器推进。
        missile.initFromWeapon(data, RVP_EnumWeaponKind.MISSILE, null, owner, start, aim,
                new Vec3(0, 0, data.resolveMuzzleSpeed(RVP_EnumWeaponKind.MISSILE)));
        missile.finalizeSpawnOrientation(aim);
        missile.previousBody = missile.getAttackAngleState().direction();
        missile.previousVelocity = missile.getDeltaMovement();
        helper.assertTrue(level.addFreshEntity(missile), "PIP 姿态测试导弹未入世");
        // 调用正常发射后的路径预热；真实区块等待不消耗飞行刻，验收也须使用同一时钟。
        missile.primeDynamicChunkPath();
        helper.onEachTick(() -> missile.checkFlightTick(helper));
        helper.succeedWhen(() -> {
            helper.assertTrue(missile.previousFlightTick >= 40, "等待前 40 个飞行刻，已核对=" + missile.previousFlightTick);
            missile.discard();
            target.discard();
        });
    }

    /** 仅替代雷达提供的实体观测；保留真实实体 Tick、制导门控、姿态积分、推进及碰撞。 */
    private static final class ObservedSACLOSMissile extends RVP_MissileEntity {
        /** 固定的服务端目标实体，代表稳定模式取得的有效观测。 */
        private final Entity observation;
        /** 本刻生产控制器是否真正执行了 PIP，防止停导也通过平滑断言。 */
        private boolean guided;
        /** 上一个已核对飞行刻的机头方向。 */
        private Vec3 previousBody;
        /** 上一个已核对飞行刻的实际速度。 */
        private Vec3 previousVelocity;
        /** 上一个已核对的飞行刻；区块等待不消耗验证次数。 */
        private int previousFlightTick;

        private ObservedSACLOSMissile(ServerLevel level, ResourceLocation id, Entity observation) {
            super(RVP_Entities.RVP_MISSILE.get(), level, id);
            this.observation = observation;
        }

        @Override
        protected void tickGuidance() {
            // 调用生产控制器，只提供实体观测，SACLOS 仍按原分派执行 PIP。
            guided = RVP_GuidanceRuntimeController.tick(this,
                    context -> RVP_GuidanceIntent.entity(observation, false, 1.0, RVP_EnumGuidanceType.SACLOS));
        }

        /** 在 GameTest 调度回调中断言，失败由测试框架接收，不在实体 Tick 内抛异常。 */
        private void checkFlightTick(GameTestHelper helper) {
            int tick = getFlightTickCount();
            if (previousFlightTick >= 40) return;
            helper.assertTrue(isAlive(), "PIP 导弹提前消失：" + getRemovalReason());
            if (tick == previousFlightTick) return;
            helper.assertTrue(tick == previousFlightTick + 1, "漏验 PIP 飞行刻：" + previousFlightTick + " -> " + tick);
            Vec3 body = getAttackAngleState().direction();
            Vec3 velocity = getDeltaMovement();
            // 调用公共角度工具，核对客户端模型最终读取的实体姿态。
            double bodyStep = Math.toDegrees(RVP_BallisticTrajectoryMath.angleBetween(previousBody, body));
            helper.assertTrue(bodyStep <= MAX_BODY_STEP_DEG, "Tick=" + tick + " 机头突变=" + bodyStep);
            helper.assertTrue(tick < 11 || guided, "Tick=" + tick + " 未实际执行 SACLOS PIP");
            // 调用生产预算出口，离架限角及其结束边界必须保持原规则。
            var limits = RVP_ProjectileMotion.resolveAeroSteeringLimits(this, getRvpData(), 0.1f);
            // 读取弹种自身上限，离架期保留更严格的正值配置。
            double cap = getRvpData().getProjectileData().getRvpTurnRateLimit();
            if (tick <= RVP_ProjectileMotion.LAUNCH_TURN_LIMIT_TICKS
                    && (cap <= 0 || cap > RVP_ProjectileMotion.LAUNCH_TURN_LIMIT_DEG)) {
                cap = RVP_ProjectileMotion.LAUNCH_TURN_LIMIT_DEG;
            }
            helper.assertTrue(Math.abs(limits.turnRateLimitDegPerTick() - cap) < 1.0E-6, "离架限角规则改变");
            double trackStep = Math.toDegrees(RVP_BallisticTrajectoryMath.angleBetween(previousVelocity, velocity));
            helper.assertTrue(trackStep <= cap + 0.01, "Tick=" + tick + " 航迹转角超限=" + trackStep);
            Vec3 axis = previousVelocity.normalize();
            double lateral = velocity.subtract(axis.scale(velocity.dot(axis))).length();
            // 调用共同动压预算，仅检查法向变化，前向发动机加速不计作过载。
            double availableG = RVP_AeroSteeringModel.availableGs(previousVelocity.length(), limits);
            helper.assertTrue(lateral <= availableG * PhysicsEngine.G + 1.0E-5, "Tick=" + tick + " 总 G 超限");
            previousBody = body;
            previousVelocity = velocity;
            previousFlightTick = tick;
        }
    }
}
