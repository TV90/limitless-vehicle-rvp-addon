package org.ywzj.rvp.client.state;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.environment;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.initialize;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.write;

class RVP_ClientScopeTransitionTest {
    @BeforeAll
    static void bootstrap() {
        // 调用现有无窗口测试引导，实际角度仍由本体和原版计算。
        initialize();
    }

    @Test
    void thirdPersonReticleRayUsesRenderedYawAndScreenUp() {
        float upward = LocalVehiclePlayer.CAMERA_UPWARD_ANGLE;
        // 调用生产射线换算，第三人称主准星扣掉观察偏角，沿最新偏航平视。
        Vec3 level = RVP_ClientScopeTransition.thirdPersonAimDirection(upward, 90, 0);
        assertTrue(level.distanceTo(new Vec3(-1, 0, 0)) < 1.0E-8);
        double radians = Math.toRadians(upward);
        // 调用同一换算核对画面横滚，偏移须沿屏幕上方而非世界竖直方向。
        Vec3 rolled = RVP_ClientScopeTransition.thirdPersonAimDirection(0, 0, 90);
        assertTrue(rolled.distanceTo(new Vec3(-Math.sin(radians), 0, Math.cos(radians))) < 1.0E-8);
    }

    @Test
    void firstScopeFrameUsesActualBarrelDirectionForBothInterpolationEndpoints() {
        // 调用无窗口环境分配器，仅隔离武器站对实体世界的依赖。
        TestStation station = environment(TestStation.class);
        // 调用本体角度设置，模拟炮口还在追第三人称目标。
        station.setXRot(12);
        station.setYRot(45);
        station.setXAimRot(60);
        station.setYAimRot(100);
        station.xBarrelSelfRot = 2;
        station.yBarrelSelfRot = -5;
        TestLocal local = new TestLocal();
        local.cameraAimRotXO = -80;
        local.cameraAimRotYO = -100;
        local.cameraAimRotZO = -90;
        local.cameraAimRotZ = 80;

        // 调用生产首帧初始化，复用本体刻更新的实际炮口角度。
        RVP_ClientScopeTransition.initializeCamera(local, station);

        assertEquals(14, local.cameraAimRotX, 0.02);
        assertEquals(40, local.cameraAimRotY, 0.02);
        assertEquals(0, local.cameraAimRotZ, 0.001);
        assertEquals(local.cameraAimRotX, local.cameraAimRotXO);
        assertEquals(local.cameraAimRotY, local.cameraAimRotYO);
        assertEquals(local.cameraAimRotZ, local.cameraAimRotZO);
        // 调用本体目标角读取，确认首帧摆镜头时仍保留机械追转请求。
        assertEquals(60, station.getXAimRot());
        assertEquals(100, station.getYAimRot());
    }

    @Test
    void smallMouseStepsAccumulateUntilEitherSignedAxisReachesTheThreshold() {
        var mouse = new RVP_ClientScopeTransition.MouseAccumulator();
        // 调用生产累计器，交替横移相互抵消，慢速纵移按同一方向累加。
        assertNull(mouse.add(0.30, -0.25));
        assertNull(mouse.add(-0.30, 0));
        assertNull(mouse.add(0, 0));
        assertEquals(new RVP_ClientScopeTransition.MouseDelta(0.20, -0.50), mouse.add(0.20, -0.25));
    }

    @Test
    void clearingMouseDropsPendingDeltasBeforeTheNextScope() {
        var mouse = new RVP_ClientScopeTransition.MouseAccumulator();
        assertNull(mouse.add(0.30, 0.25));
        // 调用生产清理，下一次开镜或换座需重新达到接管门槛。
        mouse.clear();
        assertNull(mouse.add(0.25, 0));
        assertEquals(new RVP_ClientScopeTransition.MouseDelta(0.50, 0), mouse.add(0.25, 0));
    }

    @Test
    void ordinaryTurnStartsAtActualAnglesAndOnlyUpdatesTheRequest() {
        TestStation station = environment(TestStation.class);
        // 仅补齐跳过构造器后的武器列表与载具身份，微调资格继续走真实生产判断。
        write(WeaponUnit.class, station, "weapons", new java.util.ArrayList<>());
        write(PartUnit.class, station, "vehicle", environment(WheeledVehicle.class));
        station.xRotMin = -10; station.xRotMax = 120;
        station.yRotMin = -120; station.yRotMax = 120;
        station.setXRotSpeed(7); station.setYRotSpeed(7);
        station.setXRot(100); station.setYRot(0);
        station.setXAimRot(40); station.setYAimRot(40);
        var local = new TestLocal();
        local.cameraAimRotX = 100;
        // 调用实际输入落地入口，首次累计接管不能继续沿旧预瞄目标或直接移动机构。
        assertTrue(RVP_ClientScopeTransition.turnOrdinary(local, station, 3, 0, 1));
        assertTrue(local.mouseTurnedAfterScope);
        assertTrue(station.getYAimRot() < 0, "正下方之后横移应反算机械偏航");
        assertEquals(100, station.getXRot());
        assertEquals(0, station.getYRot());
        float target = station.getYAimRot();
        assertTrue(RVP_ClientScopeTransition.turnOrdinary(local, station, Double.NaN, 1, 1));
        assertEquals(target, station.getYAimRot());
        station.xRotMax = 90;
        assertFalse(RVP_ClientScopeTransition.turnOrdinary(local, station, 1, 0, 1));
    }

    /** 只替换玩家来源，让本体实际执行观瞄的相机与玩家角度更新。 */
    private static final class TestLocal extends LocalVehiclePlayer {
        /** 无窗口测试乘员，角度沿用原版 Player/Entity 保存。 */
        private final TestPlayer player = environment(TestPlayer.class);

        @Override public Player getPlayer() { return player; }
    }

    /** 占位乘员，构造由无窗口环境分配器跳过。 */
    private static final class TestPlayer extends Player {
        private TestPlayer() { super(null, BlockPos.ZERO, 0, new GameProfile(UUID.randomUUID(), "scope_transition")); }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return false; }
    }

    /** 基座水平且朝正前方，其他角度由真实本体方法处理。 */
    private static final class TestStation extends WeaponUnit {
        private TestStation() { super(0, null, null); }
        @Override public Quaternionf baseRot() { return new Quaternionf(); }
        @Override public boolean withFocusLocker() { return true; }
        // 该 L1 夹具只验证目标写入，没有真实世界；明确无操作者，避免本体按 ID 查询缺失世界。
        @Override public net.minecraft.world.entity.LivingEntity getOwner() { return null; }
    }
}
