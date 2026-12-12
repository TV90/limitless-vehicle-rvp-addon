package org.ywzj.rvp.vehicle;

import com.google.gson.JsonParser;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.config.RVP_LauncherDeployConfig;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.environment;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.write;

/** 复现客户端多弹种槽跳过子项 tick 后，收起末帧的结构盒回弹。 */
class LauncherDeployPoseTest {
    @BeforeAll
    static void initialize() {
        // 本体载具类初始化依赖游戏注册表。
        RVP_ProjectileSimulationBootstrap.initialize();
    }

    private static WeaponUnit unit(AbstractVehicle vehicle, String name, VehicleCubeGroup group) {
        // 只补齐部件与结构的绑定，转动和碰撞盒计算沿用本体实现。
        WeaponUnit unit = environment(WeaponUnit.class);
        write(PartUnit.class, unit, "vehicle", vehicle);
        write(PartUnit.class, unit, "id", name);
        write(PartUnit.class, unit, "structureGroup", group);
        unit.xTurnGroup = group;
        VehicleCubeOBB cube = VehicleCubeOBB.defaultCube();
        cube.group = group;
        write(PartUnit.class, unit, "partCubeOBBs", List.of(cube));
        return unit;
    }

    @Test
    void stowedBoxesStayAlignedWhenClientRestoresTurretYaw() {
        var config = RVP_LauncherDeployConfig.parseList(JsonParser.parseString("""
                {"rvp_launcher_deploy":{"part_unit_id":"switch","pitch_part_unit_id":"rack",
                  "stowed_pitch":0,"deployed_pitch":-45,
                  "obb_yaw_follow":{"part_unit_id":"turn","start_pitch":-25,"end_pitch":-44}}}
                """).getAsJsonObject()).get(0);
        var vehicle = environment(WheeledVehicle.class);
        write(Entity.class, vehicle, "position", Vec3.ZERO);
        vehicle.centerOffset = Vec3.ZERO;
        var turn = unit(vehicle, "turn", new VehicleCubeGroup(null, new Quaternionf(), Vec3.ZERO));
        var rack = unit(vehicle, "rack", new VehicleCubeGroup(turn.getStructureGroup(),
                new Quaternionf(), new Vec3(0, 1, 2)));
        var body = VehicleCubeOBB.defaultCube();
        body.group = new VehicleCubeGroup(null, new Quaternionf(), Vec3.ZERO);
        write(AbstractVehicle.class, vehicle, "partUnitMap", Map.of("turn", turn, "rack", rack));
        write(AbstractVehicle.class, vehicle, "partUnits", List.of(turn, rack));
        write(AbstractVehicle.class, vehicle, "vehicleCubeOBBs", List.of());
        write(AbstractVehicle.class, vehicle, "mainCubeOBB", body);
        var box = rack.getPartCubeOBBs().get(0);
        rack.setXRot(-1);
        // 先完成最后一小段，再保持俯仰不变。每刻先让本体写回未经动画约束的父组姿态。
        for (float yaw : new float[]{93, 93, -117, 179, 0}) {
            turn.setYRot(yaw);
            turn.updateRot();
            rack.updateRot();
            vehicle.updateOBBs();
            var previous = box.positionO;
            var previousRotation = box.rotationO;
            var currentBody = body.position;
            LauncherDeployStateMachine.driveLauncherPitch(vehicle, config, 0);
            assertEquals(new Vec3(.5, 1.5, 2.5), box.position);
            assertTrue(box.rotation.equals(new Quaternionf(), 1e-6f));
            assertEquals(yaw, turn.getYRot(), "逻辑朝向不受显示姿态影响");
            assertSame(previous, box.positionO, "保留上一刻位置供插值");
            assertSame(previousRotation, box.rotationO, "保留上一刻方向供插值");
            assertSame(currentBody, body.position, "不重复更新无关结构盒");
        }
        // 再次展开时恢复跟随，不能把收起时的零偏航留在结构组上。
        turn.setYRot(90);
        turn.updateRot();
        rack.updateRot();
        vehicle.updateOBBs();
        LauncherDeployStateMachine.driveLauncherPitch(vehicle, config, -45);
        assertTrue(box.rotation.equals(new Quaternionf().rotateY((float) -Math.PI / 2)
                .rotateX((float) -Math.PI / 4), 1e-5f));
    }
}
