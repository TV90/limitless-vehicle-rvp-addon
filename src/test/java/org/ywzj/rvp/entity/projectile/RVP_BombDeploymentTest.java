package org.ywzj.rvp.entity.projectile;

import com.google.common.collect.ImmutableList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.projectile.simulation.RVP_ProjectileSimulationWeapon;
import org.ywzj.rvp.weapon.core.RVP_ProjectileEntityFactory;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawner;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.effects.RVP_DeployedBombChain;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.custom.part.data.PartUnitData;
import org.ywzj.vehicle.custom.part.data.PartUnitPojo;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.structure.OBB;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用临时武器 JSON（不写权威包）与无世界 Tick 环境验证炸弹可部署态。 */
class RVP_BombDeploymentTest {
    @TempDir
    Path temporary;
    /** 只提供平地、实体查询和刻观测的测试世界。 */
    private RVP_ProjectileSimulationLevel level;
    /** 测试实体 ID 分配器。 */
    private int nextId = 5_000;

    @BeforeAll
    static void bootstrap() {
        RVP_ProjectileSimulationBootstrap.initialize();
    }

    @BeforeEach
    void prepare() {
        level = RVP_ProjectileSimulationLevel.create(0, null);
        RVP_ProjectileSimulationBootstrap.write(Level.class, level, "random", RandomSource.create(7L));
        level.observeTick(100);
    }

    @AfterEach
    void cleanupChainQueue() {
        RVP_DeployedBombChain.clear(level);
    }

    @Test
    void withoutDeploymentConfigBlockImpactKeepsExplodeAndDiscard() throws IOException {
        RVP_WeaponData data = weapon(temporary, null);
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0, 10, 0), new Vec3(0, -1, 0));
        assertTrue(bomb.handleBlockImpact(groundHit(0, 0)));
        assertFalse(bomb.rvp$isDeployed());
        assertFalse(bomb.isAlive());
    }

    @Test
    void disabledDeploymentConfigBlockImpactKeepsExplodeAndDiscard() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":false,\"stick_to_block\":true,\"stick_to_vehicle\":true}");
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0, 10, 0), new Vec3(0, -1, 0));
        assertTrue(bomb.handleBlockImpact(groundHit(0, 0)));
        assertFalse(bomb.rvp$isDeployed());
        assertFalse(bomb.isAlive());
    }

    @Test
    void stickToBlockStopsOutsideSurfaceAndExternalDetonateRemoves() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":true,\"stick_to_vehicle\":false}");
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0.25, 0.5, 0.5), new Vec3(0, -1, 0));
        assertTrue(bomb.handleBlockImpact(groundHit(0.25, 0.5)));
        assertTrue(bomb.rvp$isDeployed());
        assertTrue(bomb.isAlive());
        assertEquals(0.0, bomb.getDeltaMovement().lengthSqr(), 1.0E-9);
        // 沿命中面法线外移 0.05 格停住。
        assertEquals(0.05, bomb.getY(), 1.0E-6);
        assertEquals(0.25, bomb.getX(), 1.0E-6);

        // 已部署态遥控起爆成功一次并移除，重复调用返回 false。
        assertTrue(bomb.rvp$detonateExternally(null));
        assertFalse(bomb.isAlive());
        assertFalse(bomb.rvp$detonateExternally(null));
    }

    @Test
    void externalDetonateWorksWhileFlyingAndSpawnerHelperResolvesByUuid() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":false,\"stick_to_vehicle\":false}");
        RVP_BombEntity flying = bomb(data, null, new Vec3(0, 20, 0), new Vec3(0, 1, 0));
        assertTrue(flying.rvp$detonateExternally(null));
        assertFalse(flying.isAlive());

        RVP_BombEntity placed = bomb(data, null, new Vec3(0, 10, 0), new Vec3(0, -1, 0));
        level.addObserver(placed);
        assertTrue(RVP_ProjectileSpawner.detonate(level, placed.getUUID()));
        assertFalse(placed.isAlive());
        // 不存在或类型不符的 UUID 返回 false。
        assertFalse(RVP_ProjectileSpawner.detonate(level, UUID.randomUUID()));
        TestLiving stand = living(new Vec3(1, 10, 1));
        assertFalse(RVP_ProjectileSpawner.detonate(level, stand.getUUID()));
    }

    @Test
    void deployedBombIgnoresApsInterceptionDetonation() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":true,\"stick_to_vehicle\":false}");
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0, 0.5, 0), new Vec3(0, -1, 0));
        assertTrue(bomb.handleBlockImpact(groundHit(0, 0)));
        // 已部署态不再响应 APS/弹间拦截起爆入口。
        bomb.rvp$detonateByAps();
        assertTrue(bomb.isAlive());
        assertTrue(bomb.rvp$isDeployed());
    }

    @Test
    void armTicksAndDeployedStateSurviveSaveAndLoad() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":true,\"stick_to_vehicle\":false,\"arm_ticks\":20}");
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0, 0.5, 0), new Vec3(0, -1, 0));
        level.observeTick(100);
        assertTrue(bomb.handleBlockImpact(groundHit(0, 0)));
        assertTrue(bomb.rvp$isDeployed());
        assertFalse(bomb.rvp$isArmed());
        level.observeTick(119);
        assertFalse(bomb.rvp$isArmed());
        level.observeTick(120);
        assertTrue(bomb.rvp$isArmed());

        CompoundTag tag = new CompoundTag();
        bomb.addAdditionalSaveData(tag);
        assertTrue(tag.getBoolean("rvpDeployed"));

        RVP_BombEntity restored = bomb(data, null, new Vec3(0, 0.5, 0), Vec3.ZERO);
        restored.readAdditionalSaveData(tag);
        assertTrue(restored.rvp$isDeployed());
        level.observeTick(120);
        assertTrue(restored.rvp$isArmed());
        level.observeTick(110);
        assertFalse(restored.rvp$isArmed());
    }

    @Test
    void deployOnSpawnWaitsForArmTicksThenTriggersOnceOnLivingTarget() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":false,\"stick_to_vehicle\":false,"
                        + "\"arm_ticks\":20,\"proximity_trigger\":true,\"trigger_radius\":5,\"trigger_targets\":[\"living\"],"
                        + "\"owner_immune\":true,\"deploy_on_spawn\":true}");
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0, 10, 0), new Vec3(0, -1, 0));
        TestLiving target = living(new Vec3(0, 10, 3));

        level.observeTick(100);
        bomb.tick();
        assertTrue(bomb.rvp$isDeployed());
        assertTrue(bomb.isAlive());
        // 未武装前即使目标在半径内也不触发。
        level.observeTick(119);
        bomb.tick();
        assertTrue(bomb.isAlive());
        // 达到 arm_ticks 后触发一次并移除。
        level.observeTick(120);
        bomb.tick();
        assertFalse(bomb.isAlive());
        assertTrue(target.isAlive());
    }

    @Test
    void proximityIgnoresTargetsOutsideRadius() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":false,\"stick_to_vehicle\":false,"
                        + "\"arm_ticks\":0,\"proximity_trigger\":true,\"trigger_radius\":4,\"trigger_targets\":[\"living\"],"
                        + "\"deploy_on_spawn\":true}");
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0, 10, 0), Vec3.ZERO);
        living(new Vec3(0, 10, 8));
        level.observeTick(100);
        bomb.tick();
        assertTrue(bomb.rvp$isDeployed());
        assertTrue(bomb.isAlive());
        living(new Vec3(0, 10, 2));
        level.observeTick(101);
        bomb.tick();
        assertFalse(bomb.isAlive());
    }

    @Test
    void vehicleOnlyTriggerIgnoresLivingAndOwnerMount() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":false,\"stick_to_vehicle\":false,"
                        + "\"arm_ticks\":0,\"proximity_trigger\":true,\"trigger_radius\":5,\"trigger_targets\":[\"vehicle\"],"
                        + "\"owner_immune\":true,\"deploy_on_spawn\":true}");
        TestLiving owner = living(new Vec3(0, 10, 20));
        RVP_BombEntity bomb = bomb(data, owner, new Vec3(0, 10, 0), Vec3.ZERO);
        living(new Vec3(0, 10, 2));
        level.observeTick(100);
        bomb.tick();
        assertTrue(bomb.isAlive(), "living 目标不应触发 vehicle-only 地雷");

        // owner 乘坐的载具在半径内：owner_immune=true 时不触发。
        HostVehicle owned = host(0, 10, 3);
        owner.riding = owned;
        level.observeTick(101);
        bomb.tick();
        assertTrue(bomb.isAlive(), "owner 所在载具不触发接近引信");

        // 另一辆非己方载具进入半径即触发。
        owner.riding = null;
        host(0, 10, 4);
        level.observeTick(102);
        bomb.tick();
        assertFalse(bomb.isAlive());
    }

    @Test
    void stickToVehicleAttachesFollowsHostAndSurvivesReload() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":false,\"stick_to_vehicle\":true}");
        host(0, 10, 0);
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0, 10, 3), new Vec3(0, 0, -4));
        assertNotNull(bomb);
        level.observeTick(100);
        bomb.tickHit();
        assertTrue(bomb.rvp$isDeployed());
        assertTrue(bomb.isAlive());
        // 线段自 z=3 射向 z=-1，命中宿主 OBB 前表面 z=1。
        assertEquals(1.0, bomb.getZ(), 1.0E-6);
        assertEquals(10.0, bomb.getY(), 1.0E-6);

        level.observeTick(101);
        bomb.tick();
        assertEquals(1.0, bomb.getZ(), 1.0E-6);
        assertTrue(bomb.isAlive());

        // 宿主移动并转向 180°：局部锚点 (0,0,1) 旋转为 (0,0,-1)。
        HostVehicle host = (HostVehicle) level.getEntity(hostUuid);
        assertNotNull(host);
        host.hostPosition = new Vec3(5, 10, 0);
        host.hostPose = new Quaternionf().rotateY((float) Math.PI);
        level.observeTick(102);
        bomb.tick();
        assertEquals(5.0, bomb.getX(), 1.0E-5);
        assertEquals(10.0, bomb.getY(), 1.0E-5);
        assertEquals(-1.0, bomb.getZ(), 1.0E-5);
        assertTrue(bomb.isAlive());

        // 存档保留已部署态、宿主 UUID 与局部锚点；读档后仍能跟随宿主。
        CompoundTag tag = new CompoundTag();
        bomb.addAdditionalSaveData(tag);
        RVP_BombEntity restored = bomb(data, null, new Vec3(0, 10, 0), Vec3.ZERO);
        restored.readAdditionalSaveData(tag);
        assertTrue(restored.rvp$isDeployed());
        level.observeTick(103);
        restored.tick();
        assertEquals(5.0, restored.getX(), 1.0E-5);
        assertEquals(-1.0, restored.getZ(), 1.0E-5);
        assertTrue(restored.isAlive());

        // 宿主被摧毁：停在最后位置且保持已部署态，遥控起爆仍可用。
        host.destroyed = true;
        host.hostPosition = new Vec3(20, 10, 0);
        level.observeTick(104);
        restored.tick();
        assertEquals(5.0, restored.getX(), 1.0E-5);
        assertEquals(-1.0, restored.getZ(), 1.0E-5);
        assertTrue(restored.rvp$isDeployed());
        assertTrue(restored.isAlive());
        assertTrue(restored.rvp$detonateExternally(null));
        assertFalse(restored.isAlive());
    }

    @Test
    void attachedMineHostDoesNotTriggerButExplosionDoesNotExcludeHost() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":false,\"stick_to_vehicle\":true,"
                        + "\"arm_ticks\":0,\"proximity_trigger\":true,\"trigger_radius\":5,"
                        + "\"trigger_targets\":[\"vehicle\"],\"owner_immune\":false}");
        HostVehicle hostA = host(0, 10, 0);
        RecordingProximityBomb mine = recordBomb(data, new Vec3(0, 10, 3), new Vec3(0, 0, -4));
        level.observeTick(100);
        mine.tickHit();
        assertTrue(mine.rvp$isDeployed());
        assertEquals(1.0, mine.getZ(), 1.0E-6, "地雷应贴在宿主载具表面");

        // 宿主自身驶动或等待不触发自己车上的地雷。
        level.observeTick(101);
        mine.tick();
        assertTrue(mine.isAlive(), "宿主载具不能触发自己车上的地雷");
        assertFalse(mine.exploded);

        // 另一辆车压炸：正常起爆，且爆炸不排除宿主 A。
        host(0, 10, 4);
        level.observeTick(102);
        mine.tick();
        assertFalse(mine.isAlive());
        assertTrue(mine.exploded);
        assertNull(mine.recordedExclude, "接近起爆不得再把宿主作为爆炸排除实体");
        assertTrue(hostA.isAlive());
    }

    @Test
    void partAnchorFollowsTurretTransformAndSurvivesReload() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":false,\"stick_to_vehicle\":true}");
        HostVehicle host = host(10, 10, 0);
        host.centerOffset = Vec3.ZERO;
        VehicleCubeGroup turretGroup = new VehicleCubeGroup(null, new Quaternionf(), new Vec3(0, 2, 0));
        PartUnitPojo pojo = new PartUnitPojo();
        pojo.id = "turret";
        pojo.name = "turret";
        pojo.renderBone = "turret_render";
        pojo.structureBone = "turret";
        PartUnit<PartUnitData> part = new PartUnit<>(0, host, new PartUnitData(pojo));
        RVP_ProjectileSimulationBootstrap.write(PartUnit.class, part, "structureGroup", turretGroup);
        host.parts = List.of(part);
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0, 20, 0), Vec3.ZERO);
        level.observeTick(100);
        Vec3 localOffset = new Vec3(1, 0, 0);
        assertTrue(bomb.rvp$deployOnVehicle(host, new Vec3(99, 99, 99), Vec3.ZERO, "turret_render", localOffset));
        // 部件枢轴 (0,2,0) + 局部偏移 (1,0,0)，叠加宿主位置 (10,10,0)。
        assertEquals(11.0, bomb.getX(), 1.0E-5);
        assertEquals(12.0, bomb.getY(), 1.0E-5);
        assertEquals(0.0, bomb.getZ(), 1.0E-5);

        // 炮塔绕 Y 轴转 90°：局部偏移 (1,0,0) 旋到 (0,0,-1)，弹体服务端位置跟着炮塔走。
        turretGroup.rotation = new Quaternionf().rotateY((float) (Math.PI / 2));
        level.observeTick(101);
        bomb.tick();
        assertEquals(10.0, bomb.getX(), 1.0E-4);
        assertEquals(12.0, bomb.getY(), 1.0E-4);
        assertEquals(-1.0, bomb.getZ(), 1.0E-4);

        // 存档保留部件锚点类型、部件标识与偏移，读档后仍跟随同一炮塔。
        CompoundTag tag = new CompoundTag();
        bomb.addAdditionalSaveData(tag);
        RVP_BombEntity restored = bomb(data, null, new Vec3(0, 20, 0), Vec3.ZERO);
        restored.readAdditionalSaveData(tag);
        level.observeTick(102);
        restored.tick();
        assertEquals(10.0, restored.getX(), 1.0E-4);
        assertEquals(-1.0, restored.getZ(), 1.0E-4);

        // 部件分离后按 detachHost 逻辑停在最后位置，不再跟随宿主移动。
        part.setDetached(true);
        level.observeTick(103);
        restored.tick();
        Vec3 frozen = restored.position();
        host.hostPosition = new Vec3(30, 10, 0);
        turretGroup.rotation = new Quaternionf();
        level.observeTick(104);
        restored.tick();
        assertEquals(frozen.x, restored.getX(), 1.0E-6);
        assertEquals(frozen.y, restored.getY(), 1.0E-6);
        assertEquals(frozen.z, restored.getZ(), 1.0E-6);
        assertTrue(restored.rvp$isDeployed());
    }

    @Test
    void deployOnVehiclePlacesAtExactSurfacePointFollowsAndSurvivesReload() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":false,\"stick_to_vehicle\":true}");
        HostVehicle host = host(10, 10, 0);
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0, 20, 0), new Vec3(0, 0, -1));
        level.observeTick(100);
        // 停在宿主 OBB 外的任意网格命中点 (10,10,2)，不做 OBB 裁剪且不触发起爆或伤害。
        assertTrue(bomb.rvp$deployOnVehicle(host, new Vec3(10, 10, 2), new Vec3(0, 0, 1)));
        assertTrue(bomb.rvp$isDeployed());
        assertTrue(bomb.isAlive());
        assertEquals(10.0, bomb.getX(), 1.0E-6);
        assertEquals(10.0, bomb.getY(), 1.0E-6);
        assertEquals(2.0, bomb.getZ(), 1.0E-6);
        assertEquals(0.0, bomb.getDeltaMovement().lengthSqr(), 1.0E-12);
        // 已部署后再调用不重复附着。
        assertFalse(bomb.rvp$deployOnVehicle(host, new Vec3(10, 10, 3), new Vec3(0, 0, 1)));

        // 宿主移动并转向 180°：局部锚点 (0,0,2) 旋转为 (0,0,-2)。
        host.hostPosition = new Vec3(20, 10, 0);
        host.hostPose = new Quaternionf().rotateY((float) Math.PI);
        level.observeTick(101);
        bomb.tick();
        assertEquals(20.0, bomb.getX(), 1.0E-5);
        assertEquals(10.0, bomb.getY(), 1.0E-5);
        assertEquals(-2.0, bomb.getZ(), 1.0E-5);

        // 存读档仍恢复粘在宿主上的局部位置，并保持外部起爆等既有逻辑。
        CompoundTag tag = new CompoundTag();
        bomb.addAdditionalSaveData(tag);
        RVP_BombEntity restored = bomb(data, null, new Vec3(0, 20, 0), Vec3.ZERO);
        restored.readAdditionalSaveData(tag);
        assertTrue(restored.rvp$isDeployed());
        level.observeTick(102);
        restored.tick();
        assertEquals(20.0, restored.getX(), 1.0E-5);
        assertEquals(-2.0, restored.getZ(), 1.0E-5);
        assertTrue(restored.rvp$detonateExternally(null));
        assertFalse(restored.isAlive());

        // 客户端调用无效，不得进入部署态。
        RVP_BombEntity clientBomb = bomb(data, null, new Vec3(0, 20, 0), Vec3.ZERO);
        RVP_ProjectileSimulationBootstrap.write(Level.class, level, "isClientSide", true);
        assertFalse(clientBomb.rvp$deployOnVehicle(host, new Vec3(20, 10, 2), new Vec3(0, 0, 1)));
        assertFalse(clientBomb.rvp$isDeployed());
    }

    @Test
    void deployedClientLerpSkipsVelocityPredictionAndKeepsThreeSteps() throws IOException {
        RVP_WeaponData data = weapon(temporary, chainDeployment(false));
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0, 10, 0), Vec3.ZERO);
        level.observeTick(100);
        bomb.tick();
        assertTrue(bomb.rvp$isDeployed());
        RVP_ProjectileSimulationBootstrap.write(Level.class, level, "isClientSide", true);
        bomb.setPos(0, 10, 0);

        level.observeTick(101);
        bomb.lerpTo(1, 10, 0, 0, 0, 3, false);
        bomb.tick();
        assertEquals(1.0 / 3.0, bomb.getX(), 1.0E-9);
        level.observeTick(102);
        bomb.lerpTo(2, 10, 0, 0, 0, 3, false);
        // 若仍做速度前瞻，第二个包的目标会加到 4；已部署态必须直接用包位置 2。
        assertEquals(2.0, (Double) RVP_ProjectileSimulationBootstrap.read(RVP_BombEntity.class, bomb, "clientLerpX"), 1.0E-9);
        bomb.tick();
        assertEquals(8.0 / 9.0, bomb.getX(), 1.0E-9);
    }

    @Test
    void flyingClientLerpKeepsVelocityPrediction() throws IOException {
        RVP_WeaponData data = weapon(temporary, null);
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0, 10, 0), Vec3.ZERO);
        RVP_ProjectileSimulationBootstrap.write(Level.class, level, "isClientSide", true);
        level.observeTick(101);
        bomb.lerpTo(1, 10, 0, 0, 0, 3, false);
        level.observeTick(102);
        bomb.lerpTo(2, 10, 0, 0, 0, 3, false);
        assertEquals(4.0, (Double) RVP_ProjectileSimulationBootstrap.read(RVP_BombEntity.class, bomb, "clientLerpX"), 1.0E-9);
    }

    @Test
    void chainDetonationRequiresExplicitOptIn() throws IOException {
        assertFalse(bomb(weapon(temporary, null), null, new Vec3(0, 10, 0), Vec3.ZERO)
                .rvp$allowsChainDetonation());
        assertFalse(bomb(weapon(temporary, chainDeployment(false)), null, new Vec3(0, 10, 0), Vec3.ZERO)
                .rvp$allowsChainDetonation());
        assertTrue(bomb(weapon(temporary, chainDeployment(true)), null, new Vec3(0, 10, 0), Vec3.ZERO)
                .rvp$allowsChainDetonation());
    }

    @Test
    void deployedServerTickKeepsExternalRotation() throws IOException {
        RVP_WeaponData data = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":true,\"stick_to_vehicle\":false}");
        RVP_BombEntity bomb = bomb(data, null, new Vec3(0, 0.5, 0), Vec3.ZERO);
        assertTrue(bomb.handleBlockImpact(groundHit(0, 0)));
        // 模拟附属模组在服务端贴面摆正待发弹模型。
        bomb.setYRot(37.0f);
        bomb.setXRot(-21.0f);
        level.observeTick(101);
        bomb.tick();
        level.observeTick(102);
        bomb.tick();
        assertEquals(37.0f, bomb.getYRot(), 1.0E-4f);
        assertEquals(-21.0f, bomb.getXRot(), 1.0E-4f);
        assertTrue(bomb.rvp$isDeployed());
    }

    @Test
    void chainQueueDetonatesNearbyDeployedBombsAfterTwoTicksAndSkipsIneligible() throws IOException {
        RVP_WeaponData chainData = weapon(temporary, chainDeployment(true));
        RVP_WeaponData nonChainData = weapon(temporary, chainDeployment(false));
        RVP_BombEntity source = deploy(chainBomb(chainData, new Vec3(0, 10, 0), 5f), 100);
        RVP_BombEntity neighbour = deploy(bomb(chainData, null, new Vec3(3, 10, 0), Vec3.ZERO), 100);
        RVP_BombEntity far = deploy(bomb(chainData, null, new Vec3(8, 10, 0), Vec3.ZERO), 100);
        RVP_BombEntity nonChain = deploy(bomb(nonChainData, null, new Vec3(2, 10, 0), Vec3.ZERO), 100);
        RVP_BombEntity flying = bomb(chainData, null, new Vec3(-3, 10, 0), Vec3.ZERO);
        RVP_BombEntity killedBeforeDue = deploy(bomb(chainData, null, new Vec3(4, 10, 0), Vec3.ZERO), 100);

        level.observeTick(100);
        RVP_DeployedBombChain.onExplosion(level, source, new Vec3(0, 10, 0), 5f);
        killedBeforeDue.discard();
        assertTrue(source.isAlive() && neighbour.isAlive() && far.isAlive() && nonChain.isAlive()
                && flying.isAlive() && killedBeforeDue.isRemoved());

        level.observeTick(101);
        RVP_DeployedBombChain.tick(level);
        assertTrue(neighbour.isAlive(), "殉爆延迟 2 Tick，提前一刻不应起爆");

        level.observeTick(102);
        RVP_DeployedBombChain.tick(level);
        assertFalse(neighbour.isAlive(), "半径内已部署待发弹应在 2 Tick 后殉爆");
        assertTrue(far.isAlive(), "半径外待发弹不受影响");
        assertTrue(nonChain.isAlive(), "未开启 chain_detonation 的已部署弹不参与殉爆");
        assertTrue(flying.isAlive(), "飞行态弹体不参与殉爆");
        assertTrue(source.isAlive(), "殉爆队列不应引爆爆源自身");
        // 同一颗被再次扫描也不重复入队/引爆。
        RVP_DeployedBombChain.onExplosion(level, source, new Vec3(0, 10, 0), 5f);
        level.observeTick(103);
        RVP_DeployedBombChain.tick(level);
        level.observeTick(104);
        RVP_DeployedBombChain.tick(level);
        assertFalse(neighbour.isAlive());
        assertTrue(far.isAlive() && nonChain.isAlive() && flying.isAlive());
    }

    @Test
    void nonChainExplosionSourceStillSchedulesNeighbourChain() throws IOException {
        RVP_WeaponData chainData = weapon(temporary, chainDeployment(true));
        RVP_WeaponData nonChainData = weapon(temporary, chainDeployment(false));
        RVP_BombEntity neighbour = deploy(bomb(chainData, null, new Vec3(3, 10, 0), Vec3.ZERO), 100);
        RVP_BombEntity source = deploy(bomb(nonChainData, null, new Vec3(0, 10, 0), Vec3.ZERO), 100);
        level.observeTick(100);
        RVP_DeployedBombChain.onExplosion(level, source, new Vec3(0, 10, 0), 5f);
        level.observeTick(102);
        RVP_DeployedBombChain.tick(level);
        assertFalse(neighbour.isAlive(), "任意 RVP 弹药爆炸都应殉爆半径内已部署待发弹，不限制爆源开关");
        assertTrue(source.isAlive(), "爆源自身不入队");
    }

    @Test
    void chainWaveDetonatesSecondaryNeighbourOnce() throws IOException {
        RVP_WeaponData chainData = weapon(temporary, chainDeployment(true));
        ChainTestBomb source = (ChainTestBomb) deploy(chainBomb(chainData, new Vec3(0, 10, 0), 5f), 100);
        ChainTestBomb b = (ChainTestBomb) deploy(chainBomb(chainData, new Vec3(3, 10, 0), 5f), 100);
        RVP_BombEntity c = deploy(bomb(chainData, null, new Vec3(0, 10, -3), Vec3.ZERO), 100);
        RVP_BombEntity d = deploy(bomb(chainData, null, new Vec3(-3, 10, 0), Vec3.ZERO), 100);
        RVP_BombEntity e = deploy(bomb(chainData, null, new Vec3(4, 10, 4), Vec3.ZERO), 100);

        level.observeTick(100);
        assertTrue(source.rvp$detonateExternally(null));
        assertFalse(source.isAlive());
        assertTrue(b.isAlive() && c.isAlive() && d.isAlive() && e.isAlive());
        level.observeTick(101);
        RVP_DeployedBombChain.tick(level);
        assertTrue(b.isAlive() && c.isAlive() && d.isAlive() && e.isAlive());

        level.observeTick(102);
        RVP_DeployedBombChain.tick(level);
        assertFalse(b.isAlive());
        assertFalse(c.isAlive());
        assertFalse(d.isAlive());
        assertTrue(e.isAlive(), "第 4 颗只被链到的 B 波及，应在 B 爆炸后的下一个 2 Tick 延迟入队");
        level.observeTick(103);
        RVP_DeployedBombChain.tick(level);
        assertTrue(e.isAlive());
        level.observeTick(104);
        RVP_DeployedBombChain.tick(level);
        assertFalse(e.isAlive(), "被殉爆弹带动的第 4 颗应在后续延迟后殉爆");
    }

    @Test
    void proximityMineExplosionChainsNearbyDeployedBomb() throws IOException {
        RVP_WeaponData mineData = weapon(temporary,
                "{\"enabled\":true,\"stick_to_block\":false,\"stick_to_vehicle\":false,"
                        + "\"arm_ticks\":0,\"proximity_trigger\":true,\"trigger_radius\":5,"
                        + "\"trigger_targets\":[\"living\"],\"deploy_on_spawn\":true,\"chain_detonation\":true}");
        RVP_WeaponData c4Data = weapon(temporary, chainDeployment(true));
        ChainTestBomb mine = chainBomb(mineData, new Vec3(0, 10, 0), 5f);
        RVP_BombEntity c4 = deploy(bomb(c4Data, null, new Vec3(3, 10, 0), Vec3.ZERO), 100);
        living(new Vec3(0, 10, 2));
        level.observeTick(100);
        level.addObserver(mine);

        mine.tick();
        assertFalse(mine.isAlive(), "地雷接近触发后应完成起爆并移除");
        assertTrue(c4.isAlive());
        level.observeTick(101);
        RVP_DeployedBombChain.tick(level);
        assertTrue(c4.isAlive());
        level.observeTick(102);
        RVP_DeployedBombChain.tick(level);
        assertFalse(c4.isAlive(), "地雷爆炸应带动半径内待发 C4 殉爆");
    }

    /** 最后一个创建的测试宿主 UUID，供跟随用例按 UUID 查询。 */
    private UUID hostUuid;

    /** 地面方块命中结果：法线向上，命中点位于 y=0 平面。 */
    private static BlockHitResult groundHit(double x, double z) {
        return new BlockHitResult(new Vec3(x, 0.0, z), Direction.UP, new BlockPos(0, -1, 0), false);
    }

    /** 殉爆用例用临时部署配置：可选的 chain_detonation 开关，其余走 deploy_on_spawn。 */
    private static String chainDeployment(boolean chain) {
        return "{\"enabled\":true,\"stick_to_block\":false,\"stick_to_vehicle\":false,"
                + "\"proximity_trigger\":false,\"deploy_on_spawn\":true,\"chain_detonation\":" + chain + "}";
    }

    /** 首 Tick 直接部署并登记进测试世界实体索引（供殉爆队列按 UUID 再次确认）。 */
    private <T extends RVP_BombEntity> T deploy(T bomb, int gameTime) {
        level.observeTick(gameTime);
        bomb.tick();
        assertTrue(bomb.rvp$isDeployed());
        level.addObserver(bomb);
        return bomb;
    }

    /** 创建带模拟爆炸回调的 RVP_BombEntity 测试弹（完整爆炸引擎不在 JVM 单测中初始化）。 */
    private ChainTestBomb chainBomb(RVP_WeaponData data, Vec3 position, float explosionRadius) {
        ChainTestBomb bomb = new ChainTestBomb(RVP_Entities.RVP_BOMB.get(), level, data.getWeaponId());
        bomb.setUUID(UUID.randomUUID());
        bomb.setId(nextId++);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, bomb, "random", RandomSource.create(11L));
        bomb.initFromWeapon(data, RVP_EnumWeaponKind.BOMB, null, null, position,
                new RVP_BaseBullet.AimRot(0, 0), Vec3.ZERO);
        bomb.testExplosionRadius = explosionRadius;
        return bomb;
    }

    /** 创建记录起爆参数的 RVP_BombEntity 测试弹，用于核对接近起爆传入的排除实体。 */
    private RecordingProximityBomb recordBomb(RVP_WeaponData data, Vec3 position, Vec3 motion) {
        RecordingProximityBomb bomb = new RecordingProximityBomb(
                RVP_Entities.RVP_BOMB.get(), level, data.getWeaponId());
        bomb.setUUID(UUID.randomUUID());
        bomb.setId(nextId++);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, bomb, "random", RandomSource.create(11L));
        bomb.initFromWeapon(data, RVP_EnumWeaponKind.BOMB, null, null, position,
                new RVP_BaseBullet.AimRot(0, 0), motion);
        return bomb;
    }

    /** 临时武器 JSON：无爆炸效果，仅验证部署状态机本身；不写入权威包。 */
    private static RVP_WeaponData weapon(Path dir, @Nullable String deploymentJson) throws IOException {
        String json = "{\"type\":\"rvp:bomb\",\"name\":\"deploy_probe\",\"life\":200,"
                + "\"projectile_data\":{\"velocity\":2,\"gravity\":-0.04,\"drag\":0.01},"
                + "\"effects_data\":{\"vehicle_impact_sparks\":false},"
                + "\"detonate_data\":{}"
                + (deploymentJson == null ? "" : ",\"deployment_data\":" + deploymentJson)
                + "}";
        Files.writeString(dir.resolve("probe.json"), json);
        return RVP_ProjectileSimulationWeapon.read(dir, "rvp:probe").data();
    }

    /** 用真实工厂与真实初始化建立服务端炸弹。 */
    private RVP_BombEntity bomb(RVP_WeaponData data, @Nullable TestLiving owner, Vec3 position, Vec3 motion) {
        RVP_BombEntity bomb = (RVP_BombEntity) RVP_ProjectileEntityFactory.create(
                RVP_EnumWeaponKind.BOMB, null, level, data);
        assertNotNull(bomb);
        bomb.setUUID(UUID.randomUUID());
        bomb.setId(nextId++);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, bomb, "random", RandomSource.create(11L));
        bomb.initFromWeapon(data, RVP_EnumWeaponKind.BOMB, null, owner, position,
                new RVP_BaseBullet.AimRot(0, 0), motion);
        return bomb;
    }

    /** 无 AI 的 LivingEntity 目标；避免初始化原版属性注册。 */
    private TestLiving living(Vec3 position) {
        TestLiving stand = RVP_ProjectileSimulationBootstrap.environment(TestLiving.class);
        stand.worldPosition = position;
        RVP_ProjectileSimulationBootstrap.write(Entity.class, stand, "bb",
                new AABB(position.x - 0.3, position.y, position.z - 0.3,
                        position.x + 0.3, position.y + 1.8, position.z + 0.3));
        RVP_ProjectileSimulationBootstrap.write(Entity.class, stand, "level", level);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, stand, "position", position);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, stand, "blockPosition", BlockPos.containing(position));
        RVP_ProjectileSimulationBootstrap.write(Entity.class, stand, "chunkPosition",
                new ChunkPos(BlockPos.containing(position)));
        RVP_ProjectileSimulationBootstrap.write(Entity.class, stand, "levelCallback", EntityInLevelCallback.NULL);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, stand, "passengers", ImmutableList.of());
        stand.setId(nextId++);
        stand.setUUID(UUID.randomUUID());
        level.addObserver(stand);
        return stand;
    }

    /** 只提供位置/姿态/碰撞盒的测试宿主载具，不加载模型与驾驶逻辑。 */
    private HostVehicle host(double x, double y, double z) {
        HostVehicle vehicle = RVP_ProjectileSimulationBootstrap.environment(HostVehicle.class);
        vehicle.hostPosition = new Vec3(x, y, z);
        vehicle.hostPose = new Quaternionf();
        RVP_ProjectileSimulationBootstrap.write(Entity.class, vehicle, "level", level);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, vehicle, "position", new Vec3(x, y, z));
        RVP_ProjectileSimulationBootstrap.write(Entity.class, vehicle, "blockPosition", BlockPos.containing(x, y, z));
        RVP_ProjectileSimulationBootstrap.write(Entity.class, vehicle, "chunkPosition",
                new ChunkPos(BlockPos.containing(x, y, z)));
        RVP_ProjectileSimulationBootstrap.write(Entity.class, vehicle, "levelCallback", EntityInLevelCallback.NULL);
        RVP_ProjectileSimulationBootstrap.write(Entity.class, vehicle, "passengers", ImmutableList.of());
        RVP_ProjectileSimulationBootstrap.write(Entity.class, vehicle, "bb",
                new AABB(x - 1, y - 1, z - 1, x + 1, y + 1, z + 1));
        vehicle.setId(nextId++);
        vehicle.setUUID(UUID.randomUUID());
        vehicle.hostObbs = List.of(new OBB(new Vector3f((float) x, (float) y, (float) z),
                new Vector3f(1f, 1f, 1f), new Quaternionf()));
        level.addObserver(vehicle);
        this.hostUuid = vehicle.getUUID();
        return vehicle;
    }

    /** 仅提供部署逻辑所需读取入口的 LivingEntity 测试目标。 */
    private static final class TestLiving extends ArmorStand {
        /** 世界坐标，格。 */ private Vec3 worldPosition = Vec3.ZERO;
        /** 是否存活。 */ private boolean dead;
        /** 当前乘坐载具。 */ private Entity riding;
        private TestLiving() { super(null, 0, 0, 0); }
        @Override public boolean isAlive() { return !dead; }
        @Override public boolean isSpectator() { return false; }
        @Override public Vec3 position() { return worldPosition; }
        @Override public Entity getVehicle() { return riding; }
    }

    /** 以模拟爆炸回调替代完整爆炸引擎：回调入口与生产 triggerExplosion 末尾的殉爆扫描一致。 */
    private static final class ChainTestBomb extends RVP_BombEntity {
        /** 本次模拟爆炸结算的实际半径，格。 */ private float testExplosionRadius;
        private ChainTestBomb(EntityType<? extends Projectile> type, Level level, ResourceLocation weaponId) {
            super(type, level, weaponId);
        }
        @Override
        protected void triggerExplosion(Vec3 pos, FuseDetonation kind, @Nullable Entity excludeEntity,
                                        @Nullable Entity impactTarget, @Nullable Vec3 impactVelocity) {
            // 调用本项目殉爆队列：仅记录爆源/爆心/半径，由队列负责后续候选筛选与延迟起爆。
            RVP_DeployedBombChain.onExplosion((ServerLevel) level(), this, pos, testExplosionRadius);
        }
    }

    /** 记录接近起爆传入的排除实体，验证宿主不再被爆炸豁免。 */
    private static final class RecordingProximityBomb extends RVP_BombEntity {
        /** 实际传给 triggerExplosion 的排除实体。 */
        private @Nullable Entity recordedExclude;
        /** triggerExplosion 是否被调用。 */
        private boolean exploded;
        private RecordingProximityBomb(EntityType<? extends Projectile> type, Level level, ResourceLocation weaponId) {
            super(type, level, weaponId);
        }
        @Override
        protected void triggerExplosion(Vec3 pos, FuseDetonation kind, @Nullable Entity excludeEntity,
                                        @Nullable Entity impactTarget, @Nullable Vec3 impactVelocity) {
            // 只记录排除实体，不初始化完整爆炸引擎。
            exploded = true;
            recordedExclude = excludeEntity;
        }
    }

    /** 测试宿主载具：仅保留部署逻辑读取的位置、姿态、OBB、部件列表与摧毁状态。 */
    private static final class HostVehicle extends WheeledVehicle {
        /** 世界坐标，格。 */ private Vec3 hostPosition = Vec3.ZERO;
        /** 完整姿态四元数。 */ private Quaternionf hostPose = new Quaternionf();
        /** 是否已进入残骸态。 */ private boolean destroyed;
        /** 线段裁剪使用的 OBB 列表。 */ private List<OBB> hostObbs = List.of();
        /** 部件锚点测试使用的部件列表。 */ private List<PartUnit<?>> parts = List.of();
        private HostVehicle() { super(null, null); }
        @Override public Vec3 position() { return hostPosition; }
        @Override public Quaternionf rotYXZ() { return new Quaternionf(hostPose); }
        @Override public boolean isDestroyed() { return destroyed; }
        @Override public List<OBB> getOBBs() { return hostObbs; }
        @Override public List<PartUnit<?>> getPartUnits() { return parts; }
        @Override public Optional<PartUnit<?>> getPartUnit(int index) {
            return index >= 0 && index < parts.size() ? Optional.of(parts.get(index)) : Optional.empty();
        }
        @Override public Optional<PartUnit<?>> getPartUnit(String id) {
            return parts.stream().filter(part -> id != null && id.equals(part.getId())).findFirst();
        }
    }
}
