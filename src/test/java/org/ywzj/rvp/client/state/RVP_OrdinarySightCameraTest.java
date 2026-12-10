package org.ywzj.rvp.client.state;

import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.ViewportEvent;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.ywzj.rvp.event.RVP_TurretTraverseHandler;
import org.ywzj.rvp.vehicle.RVP_OpticalSightMath;
import org.ywzj.rvp.vehicle.RVP_OrdinaryOpticalSight;
import org.ywzj.rvp.vehicle.BoneModuleType;
import org.ywzj.vehicle.client.handler.FirstPersonHandler;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.mixin.client.CameraMixin;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RotatableUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.*;

/** L1 执行本体 cameraAimWith、CameraMixin 插值/拆角，再接入 RVP 事件和实际输入入口。 */
class RVP_OrdinarySightCameraTest {
    /** 显式执行原生父类旋转，避免普通反射虚派发到 WeaponUnit 的整个覆写方法。 */
    private static final MethodHandle NATIVE_ROTATION = nativeRotation();
    /** 测试前的 Minecraft 单例，测试后恢复。 */ private Minecraft oldMinecraft;
    /** 测试前的乘员单例，测试后恢复。 */ private LocalVehiclePlayer oldLocal;
    /** 测试前的公开横滚缓存，测试后恢复。 */ private float oldRoll;
    /** 当前本体普通站，只有世界与毁伤环境被隔离。 */ private TestStation unit;
    /** 真实逻辑相机，只替换乘员来源和相机位置。 */ private TestLocal local;
    /** 本体相机 Mixin 的实例，只替换写入渲染器的边界。 */ private TestCamera camera;
    /** 事件携带的真实相机身份与原点，不替换生产事件的资格判断。 */ private Camera eventCamera;
    /** 生产中同一个相机状态，避免另造一条测试专用相机。 */ private RVP_OrdinarySightView view;

    @BeforeAll static void bootstrap() { initialize(); }
    @BeforeEach void prepare() {
        oldMinecraft = Minecraft.getInstance(); oldLocal = LocalVehiclePlayer.instance; oldRoll = FirstPersonHandler.zRot;
        var minecraft = environment(Minecraft.class);
        var options = environment(Options.class);
        options.setCameraType(CameraType.FIRST_PERSON);
        write(Minecraft.class, minecraft, "options", options);
        write(Minecraft.class, null, "instance", minecraft);
        local = new TestLocal();
        LocalVehiclePlayer.instance = local;
        local.viewType = LocalVehiclePlayer.ViewType.SCOPE;
        local.vehicle = environment(WheeledVehicle.class);
        // 只补齐客户端世界和挂载身份，座位解析与相机事件均执行生产路径。
        minecraft.level = environment(ClientLevel.class);
        minecraft.player = local.player;
        minecraft.cameraEntity = local.player;
        write(Entity.class, local.vehicle, "level", minecraft.level);
        write(Entity.class, local.player, "vehicle", local.vehicle);
        unit = environment(TestStation.class);
        unit.stabilized = true;
        unit.operator = local.player;
        unit.opticalSightType = WeaponUnitData.OpticalSightType.CRT;
        write(PartUnit.class, unit, "vehicle", local.vehicle);
        write(WeaponUnit.class, unit, "weapons", new ArrayList<>());
        unit.xRotMin = -10; unit.xRotMax = 120; unit.yRotMin = -120; unit.yRotMax = 120;
        unit.setXRotSpeed(7); unit.setYRotSpeed(7); unit.needPower = false;
        local.seat = new AbstractVehicle.Seat(0, unit);
        local.seat.passengerId = local.player.getId();
        local.vehicle.seats = List.of(local.seat);
        camera = new TestCamera();
        eventCamera = new Camera();
        write(Camera.class, eventCamera, "entity", local.player);
        view = (RVP_OrdinarySightView) read(RVP_ClientScopeTransition.class, null, "VIEW");
        view.clear();
        RVP_ClientFocusLock.clear();
    }
    @AfterEach void restore() {
        view.clear();
        RVP_ClientFocusLock.clear();
        LocalVehiclePlayer.instance = oldLocal;
        write(Minecraft.class, null, "instance", oldMinecraft);
        FirstPersonHandler.zRot = oldRoll;
    }

    @Test void realCameraChainCrossesNadirInBothDirectionsWithoutFlippingTheScreen() {
        Quaterniond last = null;
        for (float pitch : new float[]{89.9F, 89.99F, 89.999F, 90, 90.001F, 90.01F, 90.1F, 91, 90.01F, 90.001F, 89.999F, 89.9F}) {
            pose(pitch, 0);
            tickCamera();
            for (float partial : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) {
                Quaterniond shown = render(partial);
                assertDirection(unit, partial, shown);
                if (last != null) assertTrue(axis(last, 1, 0, 0).dot(axis(shown, 1, 0, 0)) > 0.9999, "正下方画面横轴翻转");
                last = shown;
            }
        }
    }

    @Test void tiltedBodyAndBarrelOffsetsKeepOneCompletePoseThroughTheNativeCamera() {
        body(12, 35, 30);
        unit.xBarrelSelfRot = 2; unit.yBarrelSelfRot = -5;
        pose(78, 10);
        unit.xRotO = 78; unit.yRotO = 10;
        Quaterniond last = null;
        for (float pitch : new float[]{78, 80, 85, 89.999F, 90.001F, 95, 100}) {
            pose(pitch, 10);
            tickCamera();
            for (float partial : new float[]{0, 0.5F, 1}) {
                Quaterniond shown = render(partial);
                assertDirection(unit, partial, shown);
                if (last != null) assertTrue(axis(last, 1, 0, 0).dot(axis(shown, 1, 0, 0)) > 0.99, "机体倾斜导致画面横轴跳变");
                last = shown;
            }
        }
    }

    @Test void bodyYawCompensationDoesNotRollAnOtherwiseStationaryWorldPose() {
        body(0, 0, 0);
        startView(80, 0);
        Quaterniond opening = render(1);
        for (int tick = 1; tick <= 30; tick++) {
            // 调用生产稳定器逐刻抵消机体偏航，不写机构角，也不发送鼠标输入。
            movingBody(0, tick, 0);
            moveNative(); tickCamera();
            for (float partial : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) {
                Quaterniond shown = render(partial);
                assertDirection(unit, partial, shown);
                assertTrue(axis(opening, 0, 0, 1).distance(axis(shown, 0, 0, 1)) < 0.0001, "稳定器未保持世界视线");
                assertTrue(axis(opening, 1, 0, 0).distance(axis(shown, 1, 0, 0)) < 0.0001, "机体补偿被再次计入画面横滚");
            }
        }
        assertEquals(-30, unit.getYRot(), 0.001, "必须实际发生机构补偿，而不是跳过机体运动");
    }

    @Test void oneSmallRightRequestDoesNotSpinTheScreenWhileYawCatchesUp() {
        pose(89.99F, 0); tickCamera();
        Quaterniond before = render(1);
        assertTrue(RVP_ClientScopeTransition.turnOrdinary(local, unit, 2, 0, 1));
        assertTrue(unit.getYAimRot() > 80, "测试必须触发极点附近的大偏航重定位");
        for (int tick = 0; tick < 16; tick++) {
            move(); tickCamera();
            Quaterniond shown = render(1);
            assertTrue(axis(before, 1, 0, 0).dot(axis(shown, 1, 0, 0)) > 0.9999, "机械偏航带动画面绕视线旋转");
            assertDirection(unit, 1, shown);
        }
    }

    @Test void continuousSmallInputAccumulatesAcrossNadirAndAcrossTicks() {
        for (boolean tilted : new boolean[]{false, true}) {
            view.clear(); local.mouseTurnedAfterScope = false;
            body(tilted ? 12 : 0, tilted ? 35 : 0, tilted ? 30 : 0);
            pose(89.99F, 0); tickCamera(); render(1);
            float previousTarget = unit.getXAimRot();
            for (int input = 0; input < 240; input++) {
                // 调用生产输入，不手工构造理想相机；每次位移小于本体查表角间隔。
                assertTrue(RVP_ClientScopeTransition.turnOrdinary(local, unit, 0, 0.02, 1));
                assertTrue(unit.getXAimRot() > previousTarget + 0.001, "连续小输入丢失，次数=" + input);
                previousTarget = unit.getXAimRot();
                if (input % 3 == 2) { move(); tickCamera(); render(1); }
            }
            assertTrue(unit.getXRot() > 90.25 && unit.getXRot() < 90.4, "小输入未连续越过正下方");
        }
    }

    @ParameterizedTest(name = "鼠标后机体转向 pitch={0},bodyYawStep={1}")
    @CsvSource({"89.99,0.125", "89.999,0.125", "90.001,0.125", "90.01,0.125",
            "89.99,-0.125", "89.999,-0.125", "90.001,-0.125", "90.01,-0.125"})
    void bodyYawBetweenMouseAndMechanicalTickDoesNotQuantizeTheWorldRequest(float pitch, float bodyYawStep) {
        // 调用 J16D 同类双轴普通站和实际鼠标入口；输入先发生，随后机体才在逻辑刻转向。
        mountAircraft(); fullBothAxes(); body(0, 0, 0); startView(pitch, 13.25F);
        local.mouseTurnedAfterScope = true;
        assertTrue(RVP_ClientScopeTransition.turnOrdinary(local, unit, 0, 0.02, 1));
        float requestedPitch = unit.getXAimRot(), requestedYaw = unit.getYAimRot();
        Vec3 expected = RVP_OrdinaryOpticalSight.worldDirection(unit, requestedPitch, requestedYaw);
        for (int tick = 1; tick <= 20; tick++) {
            // 只转机体偏航，所需补偿小于 7°/Tick；不重发请求掩盖稳定器对旧世界缓存的读取。
            movingBody(0, bodyYawStep * tick, 0);
            moveAircraft(); tickCamera();
            Vec3 actual = RVP_OrdinaryOpticalSight.worldDirection(unit, unit.getXRot(), unit.getYRot());
            double error = expected.distanceTo(actual);
            assertTrue(error < 0.000003, () -> "机体转向把精确鼠标请求量化：request=" + requestedPitch + "/" + requestedYaw
                    + " actual=" + unit.getXRot() + "/" + unit.getYRot() + " directionError=" + error);
            assertDirection(unit, 1, render(1));
        }
    }

    @Test void bodyRollKeepsThePreciseRequestWhenTheNativeLookupDirectionIsUnchanged() {
        mountAircraft(); fullBothAxes(); body(0, 0, 0); startView(0, 0);
        local.mouseTurnedAfterScope = true;
        // 调用实际小输入，生成仍落在本体零角查表单元内的非零双精度请求。
        assertTrue(RVP_ClientScopeTransition.turnOrdinary(local, unit, 0, 0.02, 1));
        Vec3 nativeRequest = unit.worldVec(unit.getXAimRot(), unit.getYAimRot());
        Vec3 expected = RVP_OrdinaryOpticalSight.worldDirection(unit, unit.getXAimRot(), unit.getYAimRot());
        movingBody(0, 0, 180);
        assertEquals(nativeRequest, unit.worldVec(unit.getXAimRot(), unit.getYAimRot()), "本例必须真实命中本体缓存碰撞");
        moveAircraft();
        Vec3 actual = RVP_OrdinaryOpticalSight.worldDirection(unit, unit.getXRot(), unit.getYRot());
        assertTrue(actual.distanceTo(expected) < 0.000003, "本体查表方向相等不能掩盖精确世界方向已经变化");
    }

    @Test void anExternalHostAimDoesNotReuseThePreviousManualWorldRequest() {
        mountAircraft(); fullBothAxes(); body(0, 0, 0); startView(90.001F, 13.25F);
        local.mouseTurnedAfterScope = true;
        // 调用实际鼠标入口建立快照，再提交落在同一查表单元、但精确角不同的宿主请求。
        assertTrue(RVP_ClientScopeTransition.turnOrdinary(local, unit, 0, 0.02, 1));
        request(90.00031F, 13.25F);
        Vec3 expected = unit.worldVec(unit.getXAimRot(), unit.getYAimRot());
        movingBody(0, 0.125F, 0);
        moveAircraft();
        Vec3 actualRequest = RVP_OrdinaryOpticalSight.worldDirection(unit, unit.getXAimRot(), unit.getYAimRot());
        assertTrue(actualRequest.distanceTo(expected) < 0.000003, "外部火控改写后仍沿用旧鼠标世界请求");
    }

    @Test void anotherOperatorCannotReuseThePreviousManualWorldRequest() {
        mountAircraft(); fullBothAxes(); body(0, 0, 0); startView(90.001F, 13.25F);
        local.mouseTurnedAfterScope = true;
        assertTrue(RVP_ClientScopeTransition.turnOrdinary(local, unit, 0, 0.02, 1));
        Vec3 nativeRequest = unit.worldVec(unit.getXAimRot(), unit.getYAimRot());
        var other = environment(TestPlayer.class);
        // 调用本体实体 ID 和操作者入口，验证同一站换人后回到宿主缓存，不继承旧人的精确请求。
        other.setId(local.player.getId() + 1);
        unit.operator = other;
        movingBody(0, 0.125F, 0);
        moveAircraft();
        Vec3 actualRequest = RVP_OrdinaryOpticalSight.worldDirection(unit, unit.getXAimRot(), unit.getYAimRot());
        assertTrue(actualRequest.distanceTo(nativeRequest) < 0.000003, "换操作者后仍复用旧请求快照");
    }

    @Test void horizontalInputKeepsItsScreenSideAtThePreviouslyFlippingAngles() {
        for (float pitch : new float[]{89.999F, 90, 90.001F, 90.01F, 100}) {
            view.clear(); local.mouseTurnedAfterScope = false;
            pose(pitch, 0); tickCamera();
            Quaterniond shown = render(1);
            assertTrue(RVP_ClientScopeTransition.turnOrdinary(local, unit, 2, 0, 1));
            Vec3 target = RVP_OrdinaryOpticalSight.worldDirection(unit, unit.getXAimRot(), unit.getYAimRot());
            var screen = new Quaterniond(shown).conjugate().transform(new Vector3d(target.x, target.y, target.z));
            assertTrue(screen.x < -0.001, "横移方向错误，俯仰=" + pitch);
        }
    }

    @Test void disabledStabilizerAndNewStationStartDoNotInheritTheOldScreenAxis() {
        pose(90.001F, 0); tickCamera(); render(1);
        unit.stabilized = false;
        pose(90.001F, 80); tickCamera();
        assertPose(new Quaterniond(unit.baseRot()).rotateY(Math.toRadians(-80)).rotateX(Math.toRadians(90.001F)), render(1));
        view.clear(); unit.stabilized = true;
        pose(20, -30); tickCamera();
        assertPose(new Quaterniond(unit.baseRot()).rotateY(Math.toRadians(30)).rotateX(Math.toRadians(20)), render(1));
    }

    @Test void menusAndPauseKeepTheNadirCameraThroughTheProductionEvent() {
        pose(90, 45); tickCamera();
        var expected = RVP_OpticalSightMath.rotation(90, 45, 0);
        assertPose(expected, render(1));
        var minecraft = Minecraft.getInstance();
        for (Screen screen : List.of(new ChatScreen(""), new PauseScreen(true))) {
            minecraft.screen = screen;
            // 调用真实相机事件，聊天与多人菜单不暂停时仍须保留同一画面横轴。
            assertPose(expected, render(1));
            if (screen instanceof PauseScreen) {
                write(Minecraft.class, minecraft, "pause", true);
                assertPose(expected, render(1));
            }
            minecraft.screen = null;
            write(Minecraft.class, minecraft, "pause", false);
            assertPose(expected, render(1));
        }
    }

    @Test void menuStopsFocusInputButTheActiveFocusStillOwnsTheResumedCamera() {
        pose(90, 45); tickCamera();
        Vec3 target = new Vec3(300, -200, 400);
        unit.setFocusLockPos(target);
        assertTrue(axis(render(1), 0, 0, 1).distance(new Vector3d(target.normalize().toVector3f())) < 0.00001);
        Minecraft.getInstance().screen = new ChatScreen("");
        assertFalse(RVP_ClientFocusLock.tryHandleTurn(10, 20));
        assertEquals(target, unit.getFocusLockPos());
        assertPose(RVP_OpticalSightMath.rotation(90, 45, 0), render(1));
        assertEquals(target, unit.getFocusLockPos());
        Minecraft.getInstance().screen = null;
        // 调用完整事件链，焦点覆盖必须晚于基础相机，关闭菜单后仍看向原锁点。
        assertTrue(axis(render(1), 0, 0, 1).distance(new Vector3d(target.normalize().toVector3f())) < 0.00001);
    }

    @Test void aircraftDefaultsToPreShakeViewWithoutReplacingTheActualOpticalAxis() {
        // 调用默认接入夹具，不提供载具 ID、站 ID 或任何试点配置。
        mountAircraft();
        pose(0, 0);
        tickCamera();
        assertEquals(new Vec3(0, 0, 1), RVP_ClientOpticalPod.actualRay(unit, 1).direction());
        Vec3 target = new Vec3(-200, 40, 300);
        unit.setFocusLockPos(target);
        Quaterniond shown = render(1);
        // 模拟后续事件改动横滚；会话仍读取震屏前提交的完整姿态。
        FirstPersonHandler.zRot += 50;
        assertTrue(RVP_OpticalSightMath.direction(shown).distanceTo(RVP_ClientOpticalPod.displayRay(unit, 1).direction()) < 1.0E-6);
        assertTrue(axis(shown, 1, 0, 0).distance(axis(RVP_ClientOpticalPod.displayRotation(unit, 1), 1, 0, 0)) < 1.0E-6);
        assertTrue(RVP_ClientOpticalPod.actualRay(unit, 1).direction().distanceTo(new Vec3(0, 0, 1)) < 1.0E-6);
        var gps = RVP_ClientOpticalPod.gpsRay(unit);
        assertEquals(target, RVP_ClientFocusLock.focusTarget(unit));
        assertTrue(gps.direction().distanceTo(target.subtract(gps.origin()).normalize()) < 1.0E-6);
    }

    @Test void aircraftSessionDoesNotLeakAcrossSeatsOrScopeExit() {
        // 地面夹具具备相同焦点和俯仰能力，仍不能被当作飞机吊舱。
        assertNull(RVP_ClientOpticalPod.displayRay(unit, 1));
        mountAircraft();
        unit.xRotMax = 90;
        assertNull(RVP_ClientOpticalPod.displayRay(unit, 1));
        unit.xRotMax = 120;
        var first = unit;
        unit.setFocusLockPos(new Vec3(-200, 40, 300));
        pose(0, 0);
        tickCamera();
        render(1);
        assertTrue(RVP_ClientOpticalPod.displayRay(first, 1).direction().distanceTo(new Vec3(0, 0, 1)) > 0.1);

        // 改用同一飞机上的另一站对象，未渲染时只能读取新站的实际光轴。
        unit = environment(TestStation.class);
        bindAircraftStation(unit);
        pose(0, 0);
        assertNull(RVP_ClientOpticalPod.displayRay(first, 1));
        assertTrue(RVP_ClientOpticalPod.displayRay(unit, 1).direction().distanceTo(new Vec3(0, 0, 1)) < 1.0E-6);
        local.viewType = LocalVehiclePlayer.ViewType.OPERATOR;
        assertNull(RVP_ClientOpticalPod.actualRay(unit, 1));
    }

    @Test void aircraftManualRequestKeepsHostAnglesAndAcceptsExternalAimChanges() {
        mountAircraft();
        pose(92, 14);
        local.mouseTurnedAfterScope = true;
        for (float externalYaw : new float[]{14, 45}) {
            // 用宿主公开入口模拟稳定器或火控改写，调用既有解角独立计算期望。
            unit.setYAimRot(externalYaw);
            var expected = RVP_OrdinaryOpticalSight.turn(unit, view.rotation(unit, 1), 0.4, -0.2);
            assertTrue(RVP_ClientScopeTransition.turnOrdinary(local, unit, 0.4, -0.2, 1));
            assertEquals(expected.x, unit.getXAimRot());
            assertEquals(expected.y, unit.getYAimRot());
            assertEquals(92, unit.getXRot());
            assertEquals(14, unit.getYRot());
        }
    }

    /** 接入真实固定翼类型并补齐相机边界，不使用任何资产配置。 */
    private void mountAircraft() {
        var mc = Minecraft.getInstance();
        local.vehicle = environment(FixedWingVehicle.class);
        write(Entity.class, local.vehicle, "level", mc.level);
        write(Entity.class, local.vehicle, "position", Vec3.ZERO);
        write(AbstractVehicle.class, local.vehicle, "centerOffset", Vec3.ZERO);
        write(Entity.class, local.player, "vehicle", local.vehicle);
        bindAircraftStation(unit);
        var renderer = environment(net.minecraft.client.renderer.GameRenderer.class);
        write(net.minecraft.client.renderer.GameRenderer.class, renderer, "mainCamera", eventCamera);
        write(Minecraft.class, mc, "gameRenderer", renderer);
    }

    /** 补齐实体站与操作员，仍用本体座位查询、挂点和武器站方法。 */
    private void bindAircraftStation(TestStation station) {
        station.stabilized = true;
        station.operator = local.player;
        station.opticalSightType = WeaponUnitData.OpticalSightType.CRT;
        station.xRotMin = -10; station.xRotMax = 120; station.yRotMin = -120; station.yRotMax = 120;
        station.setXRotSpeed(7); station.setYRotSpeed(7);
        write(PartUnit.class, station, "vehicle", local.vehicle);
        write(PartUnit.class, station, "data", new WeaponUnitData("sight"));
        write(PartUnit.class, station, "pivotOffset", Vec3.ZERO);
        write(WeaponUnit.class, station, "weapons", new ArrayList<>());
        local.seat = new AbstractVehicle.Seat(0, station);
        local.seat.passengerId = local.player.getId();
        local.vehicle.seats = List.of(local.seat);
    }

    @Test void menuCameraStillRejectsOtherOperatorsSeatsAndCameras() {
        pose(90, 45); tickCamera();
        Minecraft.getInstance().screen = new ChatScreen("");
        unit.operator = environment(TestPlayer.class);
        assertIgnoredCamera();
        unit.operator = local.player;
        local.seat.passengerId = -1;
        assertIgnoredCamera();
        local.seat.passengerId = local.player.getId();
        write(Camera.class, eventCamera, "entity", environment(TestPlayer.class));
        assertIgnoredCamera();
        write(Camera.class, eventCamera, "entity", local.player);
        Minecraft.getInstance().cameraEntity = environment(TestPlayer.class);
        assertIgnoredCamera();
    }

    @SuppressWarnings("unchecked")
    @Test void failedFcsClearsTheFocusWithoutDroppingTheBaseCamera() {
        pose(90, 45); tickCamera();
        unit.setFocusLockPos(new Vec3(300, -200, 400));
        var inactive = (Map<Integer, Map<String, Set<BoneModuleType>>>) read(RVP_ClientBoneModuleState.class, null, "INACTIVE_MODULES");
        var previous = inactive.put(local.vehicle.getId(), Map.of("fcs", Set.of(BoneModuleType.FCS)));
        try {
            // 调用原有 FCS 提前返回，焦点失效仍不能阻断普通站的基础相机。
            assertPose(RVP_OpticalSightMath.rotation(90, 45, 0), render(1));
            assertNull(unit.getFocusLockPos());
        } finally {
            if (previous == null) inactive.remove(local.vehicle.getId());
            else inactive.put(local.vehicle.getId(), previous);
        }
    }

    @Test void fullYawLoopsReturnToTheOpeningRollOnBothSidesOfNadir() {
        fullRange();
        for (float pitch : new float[]{30, 60, 80, 85, 89.999F, 90.001F, 100, 179.9F, 180}) {
            startView(pitch, 0);
            Quaterniond opening = render(1);
            for (int lap = 0; lap < 3; lap++) {
                for (int step = 1; step <= 72; step++) {
                    request(pitch, Mth.wrapDegrees(-step * 5F));
                    move(); tickCamera();
                    for (float partial : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) assertDirection(unit, partial, render(partial));
                }
                // 每圈机械姿态相同，完整画面也必须相同，不能只比较中心视线。
                assertEquals(pitch, unit.getXRot(), 0.0001);
                assertEquals(0, unit.getYRot(), 0.0001);
                assertPose(opening, render(1));
            }
        }
    }

    @Test void detouringAcrossNadirAndClosedPathsDoNotLeaveResidualRoll() {
        for (boolean tilted : new boolean[]{false, true}) {
            body(tilted ? 12 : 0, tilted ? 35 : 0, tilted ? 30 : 0);
            startView(80, 0);
            Quaterniond opening = render(1);
            drive(100, 0);
            Quaterniond direct = render(1);
            drive(80, 0);
            assertPose(opening, render(1));
            // 与直过底部相同的最终角，经少量偏航绕行后也必须得到同一画面横轴。
            drive(89.5F, 0); drive(89.5F, 5); drive(100, 5); drive(100, 0);
            assertPose(direct, render(1));
            drive(60, -100); drive(40, 80); drive(80, 0);
            assertPose(opening, render(1));
        }
    }

    @Test void sustainedLeftMouseTurnsCanRecenterWithoutChangingTheOpeningRoll() {
        fullRange();
        startView(80, 0);
        Quaterniond opening = render(1);
        double yawTravel = 0;
        for (int tick = 0; tick < 6000 && Math.abs(yawTravel) < 1080; tick++) {
            float before = unit.getYRot();
            // 调用真实普通站鼠标入口，保持横向拖动且始终不启用焦点锁。
            assertTrue(RVP_ClientScopeTransition.turnOrdinary(local, unit, -20, 0, 1));
            move(); tickCamera(); assertDirection(unit, 1, render(1));
            yawTravel += Mth.wrapDegrees(unit.getYRot() - before);
        }
        assertTrue(Math.abs(yawTravel) >= 1080, "持续横向输入未完成三圈偏航");
        drive(80, 0);
        assertPose(opening, render(1));
    }

    @Test void fullRangeYawSeamRemainsContinuousInBothDirections() {
        fullRange();
        for (float pitch : new float[]{80, 90.001F, 100, 180}) {
            for (int side : new int[]{-1, 1}) {
                startView(pitch, side * 179.9F);
                Quaterniond previous = render(1);
                request(pitch, -side * 179.9F);
                move(); tickCamera();
                for (float partial : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) {
                    Quaterniond shown = render(partial);
                    assertDirection(unit, partial, shown);
                    assertTrue(axis(previous, 1, 0, 0).dot(axis(shown, 1, 0, 0)) > 0.9999, "偏航经过 ±180°时画面跳变");
                    previous = shown;
                }
                request(pitch, side * 179.9F); move(); tickCamera();
                assertDirection(unit, 1, render(1));
            }
        }
    }

    @Test void shiftedOpeningYawAndBarrelOffsetsKeepPeriodicCompensationContinuous() {
        fullRange();
        unit.xBarrelSelfRot = 2; unit.yBarrelSelfRot = -5;
        startView(88, 47.5F);
        Quaterniond opening = render(1);
        for (int phase : new int[]{-180, -90, 90, 180}) {
            // 光轴正下方且零位不为零，同时覆盖补偿折返点及相对 ±180°接缝。
            drive(88, Mth.wrapDegrees(47.5F + phase - 0.1F));
            Quaterniond previous = render(1);
            request(88, Mth.wrapDegrees(47.5F + phase + 0.1F)); move(); tickCamera();
            for (float partial : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) {
                Quaterniond shown = render(partial);
                assertDirection(unit, partial, shown);
                assertTrue(axis(previous, 1, 0, 0).dot(axis(shown, 1, 0, 0)) > 0.9999, "周期补偿在零位偏移后跳变");
                previous = shown;
            }
        }
        drive(88, 47.5F);
        assertPose(opening, render(1));
    }

    @ParameterizedTest(name = "运动机体闭环 pitch={0},yaw={1},roll={2},sight={3},direction={4}")
    @CsvSource({"0,0,0,30,1,0,0", "12,35,30,80,-1,2,-5", "-25,-60,-45,100,1,-2,4",
            "45,170,80,89.99,-1,0,0", "-30,-170,-100,90.001,1,0,0", "10,60,170,160,-1,2,-5"})
    void movingBodyAndContinuousMechanicalLoopsShareOneProductionCamera(float bodyPitch, float bodyYaw, float bodyRoll,
            float sightPitch, int direction, float barrelPitch, float barrelYaw) {
        fullRange();
        unit.xBarrelSelfRot = barrelPitch; unit.yBarrelSelfRot = barrelYaw;
        body(bodyPitch, bodyYaw, bodyRoll);
        startView(sightPitch, 47.5F);
        Quaterniond opening = render(1), previous = opening;
        double travel = 0;
        for (int step = 1; step <= 216; step++) {
            double phase = Math.PI * 2 * (step % 72) / 72;
            // 三轴机体与机构同时逐刻运动，每 72 刻闭合一圈；不逐帧推进机械运动。
            movingBody(bodyPitch + (float) (12 * Math.sin(phase)), bodyYaw + (float) (25 * Math.sin(2 * phase)),
                    bodyRoll + (float) (20 * Math.sin(phase)));
            request(sightPitch + (float) (10 * Math.sin(phase)), Mth.wrapDegrees(47.5F + direction * step * 5F));
            float beforeYaw = unit.getYRot();
            moveNative(); tickCamera();
            travel += Mth.wrapDegrees(unit.getYRot() - beforeYaw);
            for (float partial : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) {
                Quaterniond shown = render(partial);
                assertDirection(unit, partial, shown);
                assertTrue(axis(previous, 1, 0, 0).dot(axis(shown, 1, 0, 0)) > 0.98, "多姿态持续转动出现横轴突跳");
                // 同一采样重读不得累乘相机运动，也不得依赖帧率。
                assertPose(shown, render(partial));
                previous = shown;
            }
            if (step % 72 == 0) {
                assertEquals(sightPitch, unit.getXRot(), 0.001);
                assertEquals(47.5F, unit.getYRot(), 0.001);
                assertPose(opening, render(1));
            }
        }
        assertEquals(direction * 1080, travel, 0.01, "必须完成三圈真实机构转动");
    }

    /** 等价分解对照先核对实际姿态一致；大偏航接缝和真实连续运动由独立矩阵覆盖。 */
    @ParameterizedTest(name = "等价世界姿态 base={0}/{1}/{2}")
    @CsvSource({"0,0,0", "12,35,30", "-25,70,150"})
    void equivalentWorldPosesKeepTheSameScreenAcrossMovingBaseDecompositions(float pitch, float yaw, float roll) {
        fullRange();
        unit.xBarrelSelfRot = 2; unit.yBarrelSelfRot = -5;
        body(pitch, yaw, roll); startView(80, 47.5F);
        List<Quaterniond> physical = new ArrayList<>(), shown = new ArrayList<>();
        for (int step = 1; step <= 144; step++) {
            double phase = Math.PI * 2 * (step % 72) / 72;
            request(80 + (float) (12 * Math.sin(phase)), Mth.wrapDegrees(47.5F + step * 5F));
            moveNative(); tickCamera();
            // 先通过静止基座的真实相机链记录独立对照，不在断言里重写生产补偿公式。
            physical.add(new Quaterniond(unit.baseRot()).rotateY(Math.toRadians(-unit.getYRot() - unit.yBarrelSelfRot))
                    .rotateX(Math.toRadians(unit.getXRot() + unit.xBarrelSelfRot)));
            shown.add(render(1));
        }
        body(pitch, yaw, roll); startView(80, 47.5F);
        double pitchMotion = 0, yawMotion = 0, rollMotion = 0;
        for (int step = 1; step <= 144; step++) {
            double phase = Math.PI * 2 * (step % 72) / 72;
            float mechanicalPitch = 80 + (float) (12 * Math.sin(phase) + 5 * Math.sin(2 * phase));
            float mechanicalYaw = Mth.wrapDegrees(47.5F + step * 5F + (float) (20 * Math.sin(phase)));
            // 从同一完整世界姿态反解另一组基座/机构分工，明确隔离机体补偿与手动扫视。
            Quaterniond mechanism = RVP_OpticalSightMath.rotation(mechanicalPitch + unit.xBarrelSelfRot,
                    mechanicalYaw + unit.yBarrelSelfRot, 0);
            Quaterniond base = new Quaterniond(physical.get(step - 1)).mul(mechanism.conjugate());
            // 仅在场景构造时以双精度拆机体角，最后写入字段才转 float；实际相机仍运行生产拆角。
            Vector3d bodyEuler = base.normalize().getEulerAnglesYXZ(new Vector3d());
            float replayPitch = (float) Math.toDegrees(bodyEuler.x), replayYaw = (float) -Math.toDegrees(bodyEuler.y),
                    replayRoll = (float) Math.toDegrees(bodyEuler.z);
            movingBody(replayPitch, replayYaw, replayRoll);
            pitchMotion = Math.max(pitchMotion, Math.abs(Mth.wrapDegrees(replayPitch - pitch)));
            yawMotion = Math.max(yawMotion, Math.abs(Mth.wrapDegrees(replayYaw - yaw)));
            rollMotion = Math.max(rollMotion, Math.abs(Mth.wrapDegrees(replayRoll - roll)));
            // 这里是完整姿态的等价分解对照，直接布置实际机构端点，避免把解角数值误差当作同姿态输入。
            // 真实逐刻机构转动及转速预算由独立的三圈运动矩阵、持续鼠标和原生前态回归覆盖。
            pose(mechanicalPitch, mechanicalYaw); tickCamera();
            for (float partial : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) assertDirection(unit, partial, render(partial));
            Quaterniond replayedActual = new Quaterniond(unit.baseRot()).rotateY(Math.toRadians(-unit.getYRot() - unit.yBarrelSelfRot))
                    .rotateX(Math.toRadians(unit.getXRot() + unit.xBarrelSelfRot));
            double physicalError = axis(physical.get(step - 1), 1, 0, 0).distance(axis(replayedActual, 1, 0, 0));
            assertTrue(physicalError < 0.000001, "对照场景必须先构造相同实际世界姿态 error=" + physicalError + " step=" + step
                    + " normalizedError=" + axis(physical.get(step - 1), 1, 0, 0).normalize().distance(axis(replayedActual, 1, 0, 0).normalize())
                    + " pitchDelta=" + (unit.getXRot() - mechanicalPitch) + " yawDelta=" + (unit.getYRot() - mechanicalYaw)
                    + " baseRightError=" + axis(base, 1, 0, 0).distance(axis(new Quaterniond(unit.baseRot()), 1, 0, 0)));
            assertPose(shown.get(step - 1), render(1));
        }
        assertTrue(pitchMotion > 1 && yawMotion > 1 && rollMotion > 1, "对照必须包含三轴实际机体运动");
    }

    @Test void verticalRightProjectionRemainsContinuousDuringAFullBodyRoll() {
        fullRange(); body(0, 0, 0); startView(80, 0);
        Quaterniond opening = render(1), previous = opening;
        for (int degree = 1; degree <= 360; degree++) {
            // 机体整圈横滚期间机构持续俯仰，明确穿过开镜参考系中右轴竖直的退化位置。
            movingBody(0, 0, degree);
            request(80 + (float) (5 * Math.sin(Math.toRadians(degree))), 0);
            moveNative(); tickCamera();
            for (float partial : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) {
                Quaterniond sample = render(partial);
                assertDirection(unit, partial, sample);
                assertTrue(axis(previous, 1, 0, 0).dot(axis(sample, 1, 0, 0)) > 0.9999,
                        "右轴投影经过竖直位置时相机突跳或出现非有限数值");
                previous = sample;
            }
        }
        assertPose(opening, render(1));
    }

    @ParameterizedTest(name = "持续鼠标 direction={0},body={1}/{2}/{3},sight={4}")
    @CsvSource({"1,12,35,30,80", "-1,-25,170,150,100"})
    void continuousMouseInputKeepsUsingTheRenderedAxesWhileTheBodyMoves(int direction, float pitch, float yaw,
            float roll, float sightPitch) {
        fullRange(); body(pitch, yaw, roll); startView(sightPitch, 0);
        double mechanicalTravel = 0;
        int screenDirectedInputs = 0;
        Quaterniond previous = render(1);
        for (int tick = 1; tick <= 600; tick++) {
            double phase = Math.PI * 2 * (tick % 120) / 120;
            float beforePitch = unit.getXRot(), beforeYaw = unit.getYRot();
            // 调用真实鼠标接管和画面轴换算；输入仅修改请求，不得直接推进机构。
            Vec3 beforeTarget = RVP_OrdinaryOpticalSight.worldDirection(unit,
                    unit.getXAimRot() + unit.xBarrelSelfRot, unit.getYAimRot() + unit.yBarrelSelfRot);
            assertTrue(RVP_ClientScopeTransition.turnOrdinary(local, unit, direction * 12, 0.2 * Math.sin(phase), 1));
            assertEquals(beforePitch, unit.getXRot()); assertEquals(beforeYaw, unit.getYRot());
            if (unit.getXAimRot() > unit.xRotMin + 1 && unit.getXAimRot() < unit.xRotMax - 1) {
                // 调用真实目标方向，对照上一帧实际显示的横轴；机械止挡上的钳制另由限位测试负责。
                Vec3 afterTarget = RVP_OrdinaryOpticalSight.worldDirection(unit,
                        unit.getXAimRot() + unit.xBarrelSelfRot, unit.getYAimRot() + unit.yBarrelSelfRot);
                Vec3 delta = afterTarget.subtract(beforeTarget);
                assertTrue(direction * axis(previous, 1, 0, 0).dot(new Vector3d(delta.x, delta.y, delta.z)) < -0.000001,
                        "运动机体下鼠标横移与真实画面横轴反向");
                screenDirectedInputs++;
            }
            movingBody(pitch + (float) (10 * Math.sin(phase)), yaw + (float) (15 * Math.sin(2 * phase)),
                    roll + (float) (20 * Math.sin(phase)));
            moveNative(); tickCamera();
            mechanicalTravel += Math.abs(unit.getXRot() - beforePitch) + Math.abs(Mth.wrapDegrees(unit.getYRot() - beforeYaw));
            for (float partial : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) {
                Quaterniond sample = render(partial);
                assertDirection(unit, partial, sample);
                assertTrue(axis(previous, 1, 0, 0).dot(axis(sample, 1, 0, 0)) > 0.98, "连续输入期间画面横轴突跳");
                previous = sample;
            }
        }
        assertTrue(mechanicalTravel > 200, "必须实际持续转动，不能以机构停在原地通过测试");
        assertTrue(screenDirectedInputs > 100, "必须在非止挡区持续核对真实屏幕轴输入");
    }

    @ParameterizedTest(name = "逐角三圈 fullPitch={0},fullYaw={1},direction={2},body={3}/{4}/{5},barrel={6}/{7}")
    @CsvSource({"false,true,1,0,0,0,0,0", "false,true,-1,0,0,0,0,0",
            "false,true,1,12,35,30,2,-5", "false,true,-1,12,35,30,2,-5",
            "false,false,1,-25,-60,-45,-2,5", "false,false,-1,-25,-60,-45,-2,5",
            "false,false,1,45,170,80,0,0", "false,false,-1,45,170,80,0,0",
            "true,true,1,0,0,0,0,0", "true,true,-1,0,0,0,0,0",
            "true,true,1,12,35,30,2,-5", "true,true,-1,12,35,30,2,-5"})
    void everyMechanicalAngleKeepsTheSameCompleteViewAcrossThreeCircuits(boolean fullPitch, boolean fullYaw, int direction,
            float bodyPitch, float bodyYaw, float bodyRoll, float barrelPitch, float barrelYaw) {
        // 调用固定翼会话夹具；分别保留有限轴、仅完整偏航和双轴完整旋转三种范围，不改生产配置。
        mountAircraft();
        if (fullPitch) fullBothAxes();
        else if (fullYaw) fullRange();
        unit.xBarrelSelfRot = barrelPitch; unit.yBarrelSelfRot = barrelYaw;
        body(bodyPitch, bodyYaw, bodyRoll);
        var pitches = degreeSamples(unit.xRotMin, unit.xRotMax, -90 - barrelPitch, 90 - barrelPitch);
        var yaws = degreeSamples(unit.yRotMin, unit.yRotMax, -90, 90);
        // 完整旋转的 +180° 与 -180° 是同一点；保留接缝两侧小数角，正负端点输入另由连续多圈用例覆盖。
        if (fullPitch) pitches.remove(Float.valueOf(unit.xRotMax));
        if (fullYaw) yaws.remove(Float.valueOf(unit.yRotMax));
        int openingYaw = !fullYaw && direction < 0 ? yaws.size() - 1 : 0;
        startView(pitches.get(0), yaws.get(openingYaw));
        Quaterniond opening = render(1), previous = opening;
        var reference = new Quaterniond[pitches.size()][yaws.size()];
        int covered = 0;
        double yawTravel = 0;
        int circuitSteps = fullYaw ? yaws.size() : 2 * (yaws.size() - 1);
        for (int lap = 1; lap <= 3; lap++) {
            for (int column = 1; column <= circuitSteps; column++) {
                int phase = column % circuitSteps;
                int yawIndex = fullYaw ? Math.floorMod(direction * column, yaws.size())
                        : Math.min(phase, circuitSteps - phase);
                if (!fullYaw && direction < 0) yawIndex = yaws.size() - 1 - yawIndex;
                float yaw = yaws.get(yawIndex), beforeYaw = unit.getYRot();
                String context = "圈=" + lap + " 偏航=" + yaw;
                for (int step = 0; step <= 2 * (pitches.size() - 1); step++) {
                    int pitchIndex = Math.min(step, 2 * (pitches.size() - 1) - step);
                    float pitch = pitches.get(pitchIndex);
                    // 先在非极点改变偏航，再逐度俯仰往返；极点也实际经过每个偏航，不能以不可观测的原地偏航请求充数。
                    request(pitch, yaw);
                    moveAircraft(); tickCamera();
                    assertEquals(pitch, unit.getXRot(), 0.0002, context);
                    assertEquals(yaw, unit.getYRot(), 0.0002, context);
                    Quaterniond shown = null;
                    for (float partial : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) {
                        shown = render(partial);
                        assertDirection(unit, partial, shown);
                        assertTrue(axis(previous, 1, 0, 0).dot(axis(shown, 1, 0, 0)) > 0.999,
                                context + " 逐角扫描时画面横轴突跳");
                        previous = shown;
                    }
                    // 每个角度都比较完整画面，不仅检查整圈终点；反向经过同一姿态也不得遗留横滚。
                    if (reference[pitchIndex][yawIndex] == null) {
                        reference[pitchIndex][yawIndex] = shown;
                        covered++;
                    } else {
                        assertPose(reference[pitchIndex][yawIndex], shown);
                    }
                }
                yawTravel += fullYaw ? Mth.wrapDegrees(unit.getYRot() - beforeYaw)
                        : Math.abs(unit.getYRot() - beforeYaw);
            }
            assertEquals(pitches.size() * yaws.size(), covered, "逐角矩阵有未实际到达的组合");
            assertEquals((fullYaw ? direction * 360 : 480) * lap, yawTravel, 0.01, "实际偏航行程不足三圈／三个往返");
            assertPose(opening, render(1));
            assertEquals(fullPitch ? -180 : -10, unit.xRotMin);
            assertEquals(fullYaw ? 180 : 120, unit.xRotMax);
            assertEquals(fullYaw ? -180 : -120, unit.yRotMin);
            assertEquals(fullYaw ? 180 : 120, unit.yRotMax);
            assertEquals(7, unit.getXRotSpeed()); assertEquals(7, unit.getYRotSpeed());
        }
    }

    @ParameterizedTest(name = "机体逐度三圈 axis={0},direction={1}")
    @CsvSource({"0,1", "0,-1", "1,1", "1,-1", "2,1", "2,-1"})
    void everyBodyAxisClosesThreeFullDegreeByDegreeTurns(int axisIndex, int direction) {
        // 调用固定翼生产入口，同时转动机体和普通站；三轴分别逐度遍历，不冒充三轴笛卡尔积穷举。
        mountAircraft(); fullRange(); body(0, 0, 0); startView(80, 0);
        Quaterniond opening = render(1), previous = opening;
        var reference = new Quaterniond[360];
        double yawTravel = 0;
        for (int step = 1; step <= 1080; step++) {
            int phase = step % 360;
            float angle = direction * step;
            movingBody(axisIndex == 0 ? angle : 0, axisIndex == 1 ? angle : 0, axisIndex == 2 ? angle : 0);
            float pitch = 80 + (float) (5 * Math.sin(Math.toRadians(phase)));
            float yaw = Mth.wrapDegrees(angle), beforeYaw = unit.getYRot();
            // 调用手动请求与单次机构推进；不以直接布置实际角替代持续转动。
            request(pitch, yaw);
            moveAircraft(); tickCamera();
            assertEquals(pitch, unit.getXRot(), 0.0002);
            assertEquals(yaw, unit.getYRot(), 0.0002);
            yawTravel += Mth.wrapDegrees(unit.getYRot() - beforeYaw);
            Quaterniond shown = null;
            for (float partial : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) {
                shown = render(partial);
                assertDirection(unit, partial, shown);
                assertTrue(axis(previous, 1, 0, 0).dot(axis(shown, 1, 0, 0)) > 0.999,
                        "机体逐度多圈时画面横轴突跳，步数=" + step);
                if (partial == 0.5F) assertPose(shown, render(partial));
                previous = shown;
            }
            if (reference[phase] == null) reference[phase] = shown;
            else assertPose(reference[phase], shown);
            if (phase == 0) assertPose(opening, shown);
        }
        assertEquals(direction * 1080, yawTravel, 0.01, "机体转动期间机构必须实际完成三圈");
    }

    @ParameterizedTest(name = "双轴全范围连续三圈 pitchDirection={0},yawDirection={1}")
    @CsvSource({"1,0", "-1,0", "0,1", "0,-1", "1,1", "1,-1", "-1,1", "-1,-1"})
    void bothFullAxesKeepTheCompleteViewThroughIndependentAndCoupledLaps(int pitchDirection, int yawDirection) {
        // 调用双轴 ±180° 夹具，独立俯仰／偏航、同向和反向联动均真实连续转动三圈。
        mountAircraft(); fullBothAxes(); body(12, 35, 30);
        float openingPitch = pitchDirection == 0 ? 80 : 0;
        startView(openingPitch, 0);
        Quaterniond opening = render(1), previous = opening;
        var reference = new Quaterniond[720];
        double pitchTravel = 0, yawTravel = 0;
        for (int step = 1; step <= 1080; step++) {
            int phase = step % 360;
            boolean coupledPole = pitchDirection != 0 && yawDirection != 0 && (phase == 90 || phase == 270);
            for (int sample = 0; sample < (coupledPole ? 2 : 1); sample++) {
                float pitch = pitchDirection == 0 ? openingPitch
                        : Mth.wrapDegrees(pitchDirection * phase) + (sample == 1 ? pitchDirection * 0.001F : 0);
                // 精确极点先保留前刻偏航，再离开 0.001° 补齐该偏航相位，不能漏掉 90°／270°。
                int yawPhase = coupledPole && sample == 0 ? phase - 1 : phase;
                float yaw = Mth.wrapDegrees(yawDirection * yawPhase);
                float beforePitch = unit.getXRot(), beforeYaw = unit.getYRot();
                // 调用正式手动请求；正向半圈显式提交 +180°，实际角仍须与 -180° 的合法周期一致。
                request(phase == 180 && pitchDirection > 0 ? 180 : pitch,
                        phase == 180 && yawDirection > 0 ? 180 : yaw);
                moveAircraft(); tickCamera();
                assertEquals(pitch, unit.getXRot(), 0.0002, "双轴全范围俯仰未跟随，步数=" + step);
                assertEquals(yaw, unit.getYRot(), 0.0002, "双轴全范围偏航未跟随，步数=" + step);
                pitchTravel += Mth.wrapDegrees(unit.getXRot() - beforePitch);
                yawTravel += Mth.wrapDegrees(unit.getYRot() - beforeYaw);
                Quaterniond shown = null;
                for (float partial : new float[]{0, 0.25F, 0.5F, 0.75F, 1}) {
                    shown = render(partial);
                    assertDirection(unit, partial, shown);
                    assertTrue(axis(previous, 1, 0, 0).dot(axis(shown, 1, 0, 0)) > 0.999,
                            "双轴同时跨接缝或极点时画面横轴突跳，步数=" + step);
                    previous = shown;
                }
                int referenceIndex = phase + sample * 360;
                if (reference[referenceIndex] == null) reference[referenceIndex] = shown;
                else assertPose(reference[referenceIndex], shown);
                if (phase == 0) {
                    assertEquals(pitchDirection * step, pitchTravel, 0.01);
                    assertEquals(yawDirection * step, yawTravel, 0.01);
                    assertPose(opening, shown);
                }
            }
        }
    }

    /** 整数角全覆盖，极点、补偿折返点和止挡另取 ±0.001°；只保留合法机械角。 */
    private static List<Float> degreeSamples(float min, float max, float... criticalAngles) {
        var samples = new TreeSet<Float>();
        for (int angle = (int) Math.ceil(min); angle <= Math.floor(max); angle++) samples.add((float) angle);
        samples.add(min); samples.add(max);
        for (float center : new float[]{min, 0, max}) {
            for (float offset : new float[]{-0.001F, 0, 0.001F}) {
                float angle = center + offset;
                if (angle >= min && angle <= max) samples.add(angle);
            }
        }
        for (float center : criticalAngles) {
            for (float offset : new float[]{-0.001F, 0, 0.001F}) {
                float angle = center + offset;
                if (angle >= min && angle <= max) samples.add(angle);
            }
        }
        return new ArrayList<>(samples);
    }

    /** L1 重放固定翼 tickRot 的 HEAD 转发和尾部缓存；真实 Mixin／实体刻由 L2 验证。 */
    private void moveAircraft() {
        float beforePitch = unit.getXRot(), beforeYaw = unit.getYRot();
        Vec3 previousWorld = (Vec3) read(WeaponUnit.class, unit, "worldVec");
        // 无构造器夹具首刻补齐世界缓存，此后只使用上一次推进后保存的实际方向。
        if (previousWorld == null) previousWorld = unit.worldVec();
        assertTrue(RVP_OrdinaryOpticalSight.advanceAircraft(unit,
                (Vec3) read(WeaponUnit.class, unit, "worldAimVec"), previousWorld));
        write(WeaponUnit.class, unit, "worldVec", unit.worldVec());
        float pitchDelta = unit.getXRot() - beforePitch;
        if (unit.xRotMax - unit.xRotMin >= 360) pitchDelta = Mth.wrapDegrees(pitchDelta);
        assertTrue(Math.abs(pitchDelta) <= 7.0001, "俯仰超过单刻机械预算或跨越有限轴止挡");
        float yawDelta = unit.getYRot() - beforeYaw;
        if (unit.yRotMax - unit.yRotMin >= 360) yawDelta = Mth.wrapDegrees(yawDelta);
        assertTrue(Math.abs(yawDelta) <= 7.0001, "偏航超过单刻机械预算或跨越有限轴止挡");
        assertTrue(unit.getXRot() >= unit.xRotMin && unit.getXRot() <= unit.xRotMax);
        assertTrue(unit.getYRot() >= unit.yRotMin && unit.getYRot() <= unit.yRotMax);
    }

    /** 双轴均放开至 ±180°，仅用于明确要求完整俯仰与偏航的测试。 */
    private void fullBothAxes() { fullRange(); unit.xRotMin = -180; }

    /** 只给本例配置完整偏航，俯仰仍为 -10..180；不改变生产或权威载具包参数。 */
    private void fullRange() { unit.xRotMax = 180; unit.yRotMin = -180; unit.yRotMax = 180; }

    /** 模拟重新开镜，成对初始化真实机械角；每个闭环期间不清理相机历史。 */
    private void startView(float pitch, float yaw) {
        view.clear(); local.mouseTurnedAfterScope = false;
        pose(pitch, yaw); unit.xRotO = pitch; unit.yRotO = yaw;
        tickCamera();
    }

    /** 通过本体目标字段和世界请求缓存接入生产机械推进。 */
    private void request(float pitch, float yaw) {
        unit.setXAimRot(pitch); unit.setYAimRot(yaw); unit.updateWorldAimVec();
    }

    /** 将闭环各段拆成原转速内的小请求，每段经过本体相机和 RVP 渲染入口。 */
    private void drive(float pitch, float yaw) {
        float fromPitch = unit.getXRot(), fromYaw = unit.getYRot();
        for (int step = 1; step <= 40; step++) {
            request(fromPitch + (pitch - fromPitch) * step / 40, fromYaw + (yaw - fromYaw) * step / 40);
            move(); tickCamera(); render(1);
        }
    }

    /** 真实本体先写相机角，再执行客户端刻末修正；不替换 cameraAimWith 的数学。 */
    private void tickCamera() {
        local.cameraAimWith(unit);
        view.update(local, unit);
    }

    /** 直接运行依赖 jar 的 CameraMixin，覆盖本体的四元数插值与 getEulerAnglesYXZ。 */
    private Quaterniond render(float partial) {
        camera.setupVehicleCamera(null, local.player, false, false, partial, null);
        var event = new ViewportEvent.ComputeCameraAngles(null, eventCamera, partial, camera.yaw, camera.pitch, FirstPersonHandler.zRot);
        // 调用生产事件分派，基础相机须经过真实的菜单、座位和操作员资格判断。
        RVP_ClientFocusLock.onCameraAngles(event);
        return RVP_OpticalSightMath.rotation(event.getPitch(), event.getYaw(), event.getRoll());
    }

    /** 非当前观瞄身份的事件不得被菜单期间的基础相机接管。 */
    private void assertIgnoredCamera() {
        var event = new ViewportEvent.ComputeCameraAngles(null, eventCamera, 1, 71, 23, 9);
        RVP_ClientFocusLock.onCameraAngles(event);
        assertEquals(71, event.getYaw()); assertEquals(23, event.getPitch()); assertEquals(9, event.getRoll());
    }

    /** 只设置场景初态，后续运动仍调用共享生产入口。 */
    private void pose(float pitch, float yaw) {
        unit.xRotO = unit.getXRot(); unit.yRotO = unit.getYRot();
        unit.setXRot(pitch); unit.setYRot(yaw); unit.setXAimRot(pitch); unit.setYAimRot(yaw);
        unit.updateWorldAimVec();
    }

    private void body(float pitch, float yaw, float roll) {
        // 无世界环境只隔离姿态写入时的网络同步，基座读取和插值仍执行本体方法。
        write(AbstractVehicle.class, local.vehicle, "xRot", pitch);
        write(AbstractVehicle.class, local.vehicle, "yRot", yaw);
        write(AbstractVehicle.class, local.vehicle, "zRot", roll);
        local.vehicle.xRotO = pitch; local.vehicle.yRotO = yaw; local.vehicle.zRotO = roll;
    }

    /** 保留机体上一刻姿态，让渲染实际采样运动中的基座，而非只检查静态倾斜。 */
    private void movingBody(float pitch, float yaw, float roll) {
        float previousPitch = local.vehicle.getXRot(), previousYaw = local.vehicle.getYRot(), previousRoll = local.vehicle.getZRot();
        // 调用既有姿态场景入口后恢复上一刻端点，插值由本体执行。
        body(pitch, yaw, roll);
        local.vehicle.xRotO = previousPitch; local.vehicle.yRotO = previousYaw; local.vehicle.zRotO = previousRoll;
    }

    /** 缓存原生 super 调用入口，仅替代未启动 Forge 时不会织入的转发边界。 */
    private static MethodHandle nativeRotation() {
        try {
            return MethodHandles.privateLookupIn(WeaponUnit.class, MethodHandles.lookup())
                    .findSpecial(RotatableUnit.class, "tickRot", MethodType.methodType(void.class), WeaponUnit.class);
        } catch (ReflectiveOperationException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    /** 先执行原生机械旋转，再执行既有 RVP 转发；覆盖真实的前态写回顺序。 */
    private void moveNative() {
        float beforePitch = unit.getXRot(), beforeYaw = unit.getYRot();
        Vec3 previousDirection = unit.worldVec();
        Vec3 requestedDirection = (Vec3) read(WeaponUnit.class, unit, "worldAimVec");
        try {
            NATIVE_ROTATION.invokeExact((WeaponUnit) unit);
        } catch (Throwable failure) {
            throw new AssertionError("原生机械旋转调用失败", failure);
        }
        // 调用实际 Mixin 转交的生产逻辑，前态必须来自原生方法而不是测试手动赋值。
        RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, requestedDirection, previousDirection);
        assertTrue(Math.abs(unit.getXRot() - beforePitch) <= 7.0001, "俯仰超过单刻机械预算");
        assertTrue(Math.abs(Mth.wrapDegrees(unit.getYRot() - beforeYaw)) <= 7.0001, "偏航超过单刻机械预算");
        assertTrue(unit.getXRot() >= unit.xRotMin - unit.xSelfRot && unit.getXRot() <= unit.xRotMax - unit.xSelfRot);
        assertTrue(unit.getYRot() >= unit.yRotMin - unit.ySelfRot && unit.getYRot() <= unit.yRotMax - unit.ySelfRot);
    }

    /** 模拟本体 super.tickRot 保存前态后，执行既有转发；真实 Mixin 生命周期另由 L2 覆盖。 */
    private void move() {
        unit.xRotO = unit.getXRot(); unit.yRotO = unit.getYRot();
        Vec3 previousDirection = unit.worldVec();
        RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, (Vec3) read(WeaponUnit.class, unit, "worldAimVec"), previousDirection);
        assertTrue(Math.abs(unit.getXRot() - unit.xRotO) <= 7.0001 && Math.abs(unit.getYRot() - unit.yRotO) <= 7.0001);
        assertTrue(unit.getXRot() >= unit.xRotMin - unit.xSelfRot && unit.getXRot() <= unit.xRotMax - unit.xSelfRot
                && unit.getYRot() >= unit.yRotMin - unit.ySelfRot && unit.getYRot() <= unit.yRotMax - unit.ySelfRot);
    }

    private static void assertDirection(WeaponUnit unit, float partial, Quaterniondc shown) {
        // 调用模型所用的插值基座，以双精度构造真实光轴，避免额外的 float 欧拉/四元数量化混入断言。
        Vec3 optical = RVP_OpticalSightMath.direction(unit.getViewXRot(partial) + unit.xBarrelSelfRot,
                unit.getViewYRot(partial) + unit.yBarrelSelfRot);
        Vec3 expected = RVP_OpticalSightMath.transform(new Quaterniond(RVP_TurretTraverseHandler.sightBaseRotation(unit, partial)), optical);
        double error = axis(shown, 0, 0, 1).distance(new Vector3d(expected.x, expected.y, expected.z));
        assertTrue(error < 0.000003, () -> "相机偏离实际机构 error=" + error + " partial=" + partial
                + " pitch=" + unit.getViewXRot(partial) + " yaw=" + unit.getViewYRot(partial));
    }

    private static Vector3d axis(Quaterniondc rotation, double x, double y, double z) {
        return new Quaterniond(rotation).transform(new Vector3d(x, y, z));
    }
    private static void assertPose(Quaterniondc expected, Quaterniondc shown) {
        assertTrue(axis(expected, 1, 0, 0).distance(axis(shown, 1, 0, 0)) < 0.00001,
                () -> "完整横轴不一致 error=" + axis(expected, 1, 0, 0).distance(axis(shown, 1, 0, 0))
                        + " expected=" + axis(expected, 1, 0, 0) + " shown=" + axis(shown, 1, 0, 0));
        assertTrue(axis(expected, 0, 0, 1).distance(axis(shown, 0, 0, 1)) < 0.00001, "完整姿态的视线不一致");
    }

    private static class TestStation extends WeaponUnit {
        /** 可切换稳定器状态，默认开启。 */ private boolean stabilized;
        /** 可切换真实操作员身份，确认菜单相机不会接管其他玩家的站。 */ private Player operator;
        private TestStation() { super(0, null, null); }
        @Override public boolean withFocusLocker() { return true; }
        @Override public boolean withStabilizer() { return stabilized; }
        @Override public boolean isDestroyed() { return false; }
        @Override public Player getOwner() { return operator; }
    }
    private static class TestLocal extends LocalVehiclePlayer {
        /** 无窗口测试乘员，真实角度由原版实体保存。 */ private final TestPlayer player = environment(TestPlayer.class);
        @Override public Player getPlayer() { return player; }
        @Override public Vec3 cameraPosition(PartUnit<?> part, float partial) { return Vec3.ZERO; }
    }
    private static class TestPlayer extends LocalPlayer {
        private TestPlayer() { super(null, null, null, null, null, false, false); }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return false; }
    }
    private static class TestCamera extends CameraMixin {
        /** 本体写入渲染相机的偏航。 */ private float yaw;
        /** 本体写入渲染相机的俯仰。 */ private float pitch;
        @Override protected void setRotation(float yaw, float pitch) { this.yaw = yaw; this.pitch = pitch; }
        @Override protected void setPosition(double x, double y, double z) {}
        @Override protected void move(double distance, double vertical, double horizontal) {}
        @Override protected double getMaxZoom(double distance) { return distance; }
        @Override public float getXRot() { return pitch; }
    }
}
