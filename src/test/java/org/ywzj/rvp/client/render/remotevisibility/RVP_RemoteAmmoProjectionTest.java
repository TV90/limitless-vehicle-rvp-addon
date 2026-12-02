package org.ywzj.rvp.client.render.remotevisibility;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterEach;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.client.renderer.culling.Frustum;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteAmmoVisualRenderer.AmmoRenderEntry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_BombEntity;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationLevel;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteAmmoVisualState;
import org.ywzj.vehicle.custom.serialize.GsonUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 普通弹体模型与远粒子共用需求的纯计算回归，不启动客户端。 */
class RVP_RemoteAmmoProjectionTest {
    /** 复用既有注册准备，不启动完整客户端或客户端测试框架。 */
    @BeforeAll static void initialize() { RVP_ProjectileSimulationBootstrap.initialize(); }

    /** 清理真实授权与渲染缓存，避免测试借用旧粒子投影。 */
    @AfterEach void clear() {
        RVP_ClientRemoteAmmoVisualState.clear();
        RVP_RemoteAmmoVisualRenderer.clear();
    }

    /** 同一飞行加载往返：真实实体和 loaded 接管不进入克隆粒子提交口。 */
    @Test void onlyAnUnloadedAuthorizedCloneReachesTheParticleEmitter() {
        var clone = particle(true, true);
        var loaded = particle(true, false);
        loaded.setId(clone.getId());
        loaded.setUUID(clone.getUUID());
        var displayed = new Vec3(17, 75, 900);
        var entry = new AmmoRenderEntry(clone, displayed, false);
        var positions = new ArrayList<Vec3>();
        java.util.function.BiConsumer<RVP_BaseBullet, Vec3> emit = (shot, position) -> positions.add(position);
        assertFalse(RVP_RemoteAmmoVisualRenderer.emitParticleClone(entry, loaded, true, true, emit));
        assertFalse(RVP_RemoteAmmoVisualRenderer.emitParticleClone(new AmmoRenderEntry(loaded, displayed, true),
                loaded, true, true, emit));
        assertTrue(positions.isEmpty());
        assertTrue(RVP_RemoteAmmoVisualRenderer.emitParticleClone(entry, null, true, true, emit));
        assertSame(displayed, positions.get(0));
        assertFalse(RVP_RemoteAmmoVisualRenderer.emitParticleClone(entry, loaded, true, true, emit));
        assertTrue(RVP_RemoteAmmoVisualRenderer.emitParticleClone(entry, null, true, true, emit));
        assertEquals(List.of(displayed, displayed), positions);
        // 同 ID 的另一 UUID 也不能放行旧克隆，等待匹配的新快照。
        loaded.setUUID(java.util.UUID.randomUUID());
        assertFalse(RVP_RemoteAmmoVisualRenderer.emitParticleClone(entry, loaded, true, true, emit));
        assertFalse(RVP_RemoteAmmoVisualRenderer.emitParticleClone(new AmmoRenderEntry(loaded, displayed, false),
                null, true, true, emit));
    }

    /** 无授权、已过窗口、普通模式和时钟回退都不会借新入口发射。 */
    @Test void authorizationAndFreshnessWindowsStayIndependentOfCachedParticles() {
        var clone = particle(true, true);
        var entry = new AmmoRenderEntry(clone, new Vec3(0, 75, 600), false);
        var positions = new ArrayList<Vec3>();
        java.util.function.BiConsumer<RVP_BaseBullet, Vec3> emit = (shot, position) -> positions.add(position);
        var dimension = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
        RVP_ClientRemoteAmmoVisualState.replace(dimension, Set.of(clone.getId()), Map.of(), 100);
        RVP_ClientRemoteAmmoVisualState.replace(dimension, Set.of(), Map.of(), 101);
        assertTrue(RVP_RemoteAmmoVisualRenderer.emitParticleClone(entry, null,
                RVP_ClientRemoteAmmoVisualState.containsForTrail(dimension, clone.getId(), 110), true, emit));
        assertFalse(RVP_RemoteAmmoVisualRenderer.emitParticleClone(entry, null,
                RVP_ClientRemoteAmmoVisualState.containsForTrail(dimension, clone.getId(), 111), true, emit));
        assertFalse(RVP_RemoteAmmoVisualRenderer.emitParticleClone(entry, null, true, false, emit));
        assertFalse(RVP_RemoteAmmoVisualRenderer.emitParticleClone(entry, null, false, true, emit));
        assertFalse(RVP_RemoteAmmoVisualRenderer.emitParticleClone(new AmmoRenderEntry(particle(false, true),
                entry.position(), false), null, true, true, emit));
        assertEquals(1, positions.size());
        assertTrue(RVP_RemoteAmmoVisualRenderer.isFreshParticleSample(125, 100, 5));
        assertFalse(RVP_RemoteAmmoVisualRenderer.isFreshParticleSample(126, 100, 5));
        assertFalse(RVP_RemoteAmmoVisualRenderer.isFreshParticleSample(99, 100, 5));
        assertFalse(RVP_RemoteAmmoVisualRenderer.isFreshParticleSample(100, null, 5));
        assertFalse(RVP_RemoteAmmoVisualRenderer.isFreshParticleSample(Integer.MAX_VALUE, Integer.MIN_VALUE, 72000));
    }

    /** 配置恢复和清理都走实际弹体数据读取；普通配置不会被误隐藏。 */
    @Test void remoteReadsRestoreBothModesAndConfigurationChanges() {
        var clone = particle(true, true);
        assertTrue(clone.isParticleProjectileVisual());
        var data = clone.getParticleProjectileData();
        RVP_ProjectileSimulationBootstrap.write(data.getClass(), data, "enabled", false);
        clone.readData(new CompoundTag());
        assertFalse(clone.isParticleProjectileVisual());
        assertFalse(clone.getEntityData().get(RVP_BaseBullet.DATA_PARTICLE_PROJECTILE));
        RVP_ProjectileSimulationBootstrap.write(data.getClass(), data, "enabled", true);
        assertTrue(clone.isParticleProjectileVisual());
        assertTrue(clone.getEntityData().get(RVP_BaseBullet.DATA_PARTICLE_PROJECTILE));
        assertFalse(particle(false, true).isParticleProjectileVisual());
    }

    /** 合法纯粒子来源不需要普通模型资源或模型顶点，仍沿冻结位置规划远粒子。 */
    @Test void particleOnlySourceNeedsNeitherFallbackModelNorSubmittedGeometry() {
        var clone = particle(true, true);
        assertTrue(RVP_RemoteAmmoVisualRenderer.isReadyForHandover(clone, null));
        assertTrue(RVP_RemoteAmmoVisualRenderer.needsParticleProjection(true, false, false));
        assertFalse(RVP_RemoteAmmoVisualRenderer.needsParticleProjection(false, false, false));
        var position = new Vec3(0, 0, -600);
        var entries = List.of(new AmmoRenderEntry(clone, position, false));
        var demands = RVP_RemoteAmmoVisualRenderer.ordinaryProjectionDemands(Vec3.ZERO, new Matrix4f(), entries);
        var model = RVP_RemoteVehicleProjection.plan(world(), demands).orElseThrow();
        var particles = RVP_RemoteVehicleProjection.planDistantParticles(world(), demands).orElseThrow();
        assertEquals(model.requiredFarPlane(), particles.requiredFarPlane());
        assertTrue(particles.offscreenFarPlane() >= 648);
    }

    /** 高空真实来源退出后，旧主体/尾迹继续保有投影；缓存不授予新发射权限。 */
    @Test void loadedParticleSourceRetainsProjectionUntilOldParticlesCanExpire() {
        var loaded = particle(true, false);
        RVP_RemoteAmmoVisualRenderer.retainParticleProjection(new AmmoRenderEntry(loaded, new Vec3(0, 0, -600), true), 100);
        assertTrue(RVP_RemoteAmmoVisualRenderer.retainsParticleProjection(126));
        assertFalse(RVP_RemoteAmmoVisualRenderer.retainsParticleProjection(127));
        assertEquals(600, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(0, 0, 600,
                RVP_RemoteAmmoVisualRenderer.retainsParticleProjection(126)));
        assertEquals(0, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(0, 0, 600,
                RVP_RemoteAmmoVisualRenderer.retainsParticleProjection(127)));
        assertTrue(RVP_RemoteAmmoVisualRenderer.needsParticleProjection(false, false, true));
        assertFalse(RVP_RemoteAmmoVisualRenderer.emitParticleClone(new AmmoRenderEntry(loaded,
                new Vec3(0, 0, -600), true), null, true, true, (shot, position) -> fail("真实来源不应补发")));
        RVP_RemoteAmmoVisualRenderer.clear();
        assertFalse(RVP_RemoteAmmoVisualRenderer.retainsParticleProjection(100));
    }

    /** 使用真实构造器和现有配置读取；真实初始化/快照链另由 L2 覆盖。 */
    private static RVP_BombEntity particle(boolean enabled, boolean clone) {
        var level = RVP_ProjectileSimulationLevel.create(-100, null);
        var shot = new RVP_BombEntity(RVP_Entities.RVP_BOMB.get(), level,
                ResourceLocation.fromNamespaceAndPath("ywzj_rvp", "particle_projection_test"));
        var data = GsonUtil.GSON.fromJson("{\"effects_data\":{\"particle_projectile_data\":{\"enabled\":"
                + enabled + ",\"particle_type\":\"rvp:white_phosphorus\"}}}", RVP_WeaponData.class);
        RVP_ProjectileSimulationBootstrap.write(RVP_BaseBullet.class, shot, "rvpData", data);
        shot.getEntityData().set(RVP_BaseBullet.DATA_PARTICLE_PROJECTILE, enabled);
        if (clone) shot.readData(new CompoundTag());
        return shot;
    }

    /** 没有虚拟弹或额外大 far 时，普通弹的实际三维显示位置仍须被覆盖。 */
    @Test
    void ordinaryHighAltitudeAmmoUsesActualDisplayDistance() {
        double distance = Math.hypot(4000, 1200);
        // 调用生产入口，旧的固定 4096 距离会遗漏此目标及包围余量。
        double demand = RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(distance, 0, 4096, false);
        var plan = RVP_RemoteVehicleProjection.plan(world(), List.of(
                new RVP_RemoteVehicleProjection.FarPlaneDemand(demand, 32))).orElseThrow();
        assertEquals(distance + 32 + RVP_RemoteVehicleProjection.SAFETY_MARGIN, plan.requiredFarPlane(), .001);
        assertTrue(plan.offscreenFarPlane() >= distance + 32 + RVP_RemoteVehicleProjection.SAFETY_MARGIN);
    }

    /** 模型退出后仍保留旧烟所需距离，消散结束才允许缩回当前显示需求。 */
    @Test
    void retainedTrailsKeepTheirFarPlaneUntilTheyExpire() {
        // 调用实际保持规则，普通来源和虚拟来源都不能缩短仍在消散的尾迹。
        assertEquals(6000, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(0, 0, 6000, true));
        assertEquals(0, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(0, 0, 6000, false));
        assertEquals(8192, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(4200, 2000, 0, false));
        assertEquals(9000, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(4200, 9000, 0, false));
        assertEquals(12000, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(4200, 2000, 12000, false));
    }

    /** 已加载接管和已授权克隆都读取实际提交位置，不能回退到快照原点或水平距离。 */
    @Test
    void loadedAndCloneDemandsShareTheFrozenRenderPositions() {
        Vec3 camera = new Vec3(20, 80, -40);
        Vec3 displayed = camera.add(4000, 1200, 0);
        Matrix4f view = new Matrix4f().lookAt(0, 0, 0, 4000, 1200, 0, 0, 1, 0);
        for (boolean loaded : List.of(true, false)) {
            // 调用生产冻结条目和需求生成入口；此测试只需位置，不创建或运行游戏实体。
            var entries = List.of(new AmmoRenderEntry(null, displayed, loaded));
            double distance = RVP_RemoteAmmoVisualRenderer.ordinaryProjectionDistance(camera, entries);
            var demands = RVP_RemoteAmmoVisualRenderer.ordinaryProjectionDemands(camera, view, entries);
            assertEquals(Math.hypot(4000, 1200), distance, .000001);
            assertEquals(distance, demands.get(0).cameraDistance(), .000001);
            assertEquals(distance - 32, demands.get(0).minimumViewDepth(), .001);
            var model = RVP_RemoteVehicleProjection.plan(world(), demands).orElseThrow();
            var particles = RVP_RemoteVehicleProjection.planDistantParticles(world(), demands).orElseThrow();
            assertEquals(model.requiredFarPlane(), particles.requiredFarPlane(), .001);
            assertTrue(model.offscreenFarPlane() >= distance + 48);
            assertTrue(particles.offscreenFarPlane() >= distance + 48);
            Frustum finalModelFrustum = new Frustum(view, model.offscreenProjection());
            finalModelFrustum.prepare(camera.x, camera.y, camera.z);
            assertTrue(finalModelFrustum.isVisible(AABB.ofSize(displayed, 4, 4, 4)));
        }
    }

    /** 无效距离不能污染投影保持；普通需求仍由生产规划器执行既有硬上限。 */
    @Test
    void invalidDistancesAndHardLimitStaySafe() {
        // 调用生产需求保持和投影入口，覆盖非有限输入及硬上限。
        assertEquals(0, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(Double.NaN, Double.NaN, Double.NaN, true));
        assertEquals(100, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(100, Double.POSITIVE_INFINITY, 10, false));
        double distance = RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(100000, 0, 0, false);
        var plan = RVP_RemoteVehicleProjection.plan(world(), List.of(
                new RVP_RemoteVehicleProjection.FarPlaneDemand(distance, 32, distance - 32))).orElseThrow();
        assertEquals(RVP_RemoteVehicleProjection.MAX_FAR_PLANE, plan.requiredFarPlane());
    }

    /** 创建受控原生投影，不能借用其他模型阶段留下的大 far。 */
    private static Matrix4f world() {
        return new Matrix4f().perspective((float) Math.toRadians(70), 16F / 9F, .05F, 512);
    }
}
