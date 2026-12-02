package org.ywzj.rvp.client.particle;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_BombEntity;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationLevel;
import org.ywzj.rvp.weapon.data.RVP_ParticleProjectileData;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteAmmoVisualRenderer;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteAmmoVisualState;
import org.ywzj.vehicle.custom.serialize.GsonUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.Set;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_ParticleProjectileEmitterTest {

    /** 复用已有最小注册准备，在首次引用 Level 子类之前建立真实弹体类型。 */
    @BeforeAll static void initialize() { RVP_ProjectileSimulationBootstrap.initialize(); }

    /** 清理真实生产缓存，测试之间不借用上一发弹体的路径。 */
    @AfterEach void clearSamples() {
        RVP_RemoteAmmoVisualRenderer.clear();
        RVP_ClientRemoteAmmoVisualState.clear();
    }

    /** 多帧只取第一个冻结显示位置；克隆实体 tickCount 保持不变。 */
    @Test void sameVisualTickEmitsOnceAndNextTickAdvancesClone() {
        var shot = projectile("");
        var output = new CapturedOutput();
        sample(shot, new Vec3(10, 5, 0), 10, false, output);
        sample(shot, new Vec3(11, 5, 0), 10, false, output);
        assertEquals(1, output.bodies.size());
        sample(shot, new Vec3(12, 5, 0), 11, false, output);
        assertEquals(2, output.bodies.size());
        assertEquals(List.of(new Vec3(10, 5, 0)), output.trails.stream().map(Submitted::position).toList());
        assertEquals(0, shot.tickCount);
    }

    /** 暂停多帧不新增，恢复只采当前位置，不把中断前的点沉积为长路径。 */
    @Test void pauseAndInterruptedTicksBreakHistoryWithoutCatchUp() {
        var shot = projectile("");
        var output = new CapturedOutput();
        sample(shot, new Vec3(10, 5, 0), 10, false, output);
        for (int frame = 0; frame < 20; frame++) sample(shot, new Vec3(100, 5, 0), 10, true, output);
        assertEquals(1, output.bodies.size());
        sample(shot, new Vec3(100, 5, 0), 11, false, output);
        assertTrue(output.trails.isEmpty());
        sample(shot, new Vec3(300, 5, 0), 15, false, output);
        assertTrue(output.trails.isEmpty());
        sample(shot, new Vec3(301, 5, 0), 16, false, output);
        assertEquals(List.of(new Vec3(300, 5, 0)), output.trails.stream().map(Submitted::position).toList());
    }

    /** 直接使用冻结显示位置，跨越旧 512 格门时保持同一来源的连续历史。 */
    @Test void frozenDisplayPositionKeepsTrailsAcrossTheFormerDistanceBoundary() {
        var shot = projectile("");
        shot.setPos(5000, 5000, 5000);
        var output = new CapturedOutput();
        sample(shot, new Vec3(0, 511, 0), 10, false, output);
        sample(shot, new Vec3(0, 512, 0), 11, false, output);
        assertEquals(new Vec3(0, 511, 0), output.bodies.get(0).position());
        assertEquals(1, output.trails.size());
        sample(shot, new Vec3(0, 512.001, 0), 12, false, output);
        assertEquals(2, output.trails.size());
        sample(shot, new Vec3(0, 510, 0), 13, false, output);
        assertEquals(3, output.trails.size());
        sample(shot, new Vec3(0, 509, 0), 14, false, output);
        assertEquals(4, output.trails.size());
        assertEquals(new Vec3(0, 512.001, 0), output.trails.get(2).position());
    }

    /** 同一飞行身份的重建对象不重复发射，也不能连接旧实例留下的尾迹。 */
    @Test void rebuiltCloneAndLoadedRoundTripShareTheTickClaimButNotOldPaths() {
        var clone = projectile("");
        var loaded = projectile("");
        loaded.setId(clone.getId());
        loaded.setUUID(clone.getUUID());
        var rebuilt = projectile("");
        rebuilt.setId(clone.getId());
        rebuilt.setUUID(clone.getUUID());
        var output = new CapturedOutput();
        sample(clone, new Vec3(10, 5, 0), 10, false, output);
        sample(loaded, new Vec3(20, 5, 0), 10, false, output);
        assertEquals(1, output.bodies.size());
        sample(loaded, new Vec3(21, 5, 0), 11, false, output);
        sample(rebuilt, new Vec3(30, 5, 0), 12, false, output);
        sample(loaded, new Vec3(40, 5, 0), 13, false, output);
        assertEquals(4, output.bodies.size());
        assertTrue(output.trails.isEmpty());
    }

    /** 整数 ID 相同而 UUID 不同是新飞行；同对象 load 改写 UUID 也不能继承旧路径。 */
    @Test void reusedEntityIdAndChangedUuidDoNotShareHistory() {
        var shot = projectile("");
        var another = projectile("");
        another.setId(shot.getId());
        var output = new CapturedOutput();
        sample(shot, new Vec3(10, 5, 0), 10, false, output);
        sample(another, new Vec3(30, 5, 0), 10, false, output);
        assertEquals(2, output.bodies.size());
        shot.setUUID(UUID.randomUUID());
        sample(shot, new Vec3(50, 5, 0), 11, false, output);
        assertTrue(output.trails.isEmpty());
    }

    /** 合法远距来源继续沉积尾迹，主体超过 512 格的降采样保持原样。 */
    @Test void distantBodiesKeepTheirSamplingRateWhileTrailsContinue() {
        var shot = projectile("");
        var output = new CapturedOutput();
        for (long tick = 10; tick <= 14; tick++) sample(shot, new Vec3(600 + tick, 5, 0), tick, false, output);
        assertEquals(3, output.bodies.size());
        assertEquals(4, output.trails.size());
        assertEquals(new Vec3(610, 5, 0), output.trails.get(0).position());
    }

    /** 远距入口的正式授权门决定发射资格，退出及重入不能连接旧路径。 */
    @Test void authorizedRemoteTrailUsesFrozenPositionsBeyond512AndStopsWhenPermissionEnds()
            throws ReflectiveOperationException {
        var clone = projectile("");
        clone.readData(new CompoundTag());
        clone.setPos(5000, 5000, 5000);
        var output = new CapturedOutput();
        var dimension = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
        RVP_ClientRemoteAmmoVisualState.replace(dimension, Set.of(clone.getId()), Map.of(), 100);
        assertTrue(emitClone(clone, new Vec3(700, 5, 0), 10, null, true, true, output));
        assertTrue(emitClone(clone, new Vec3(700.5, 5, 0), 10, null, true, true, output));
        assertTrue(emitClone(clone, new Vec3(701, 5, 0), 11, null, true, true, output));
        assertEquals(List.of(new Vec3(700, 5, 0)), output.trails.stream().map(Submitted::position).toList());
        assertEquals(1, output.bodies.size());
        RVP_ClientRemoteAmmoVisualState.replace(dimension, Set.of(), Map.of(), 101);
        assertTrue(emitClone(clone, new Vec3(702, 5, 0), 12, null,
                RVP_ClientRemoteAmmoVisualState.containsForTrail(dimension, clone.getId(), 110), true, output));
        assertTrue(!emitClone(clone, new Vec3(703, 5, 0), 13, null,
                RVP_ClientRemoteAmmoVisualState.containsForTrail(dimension, clone.getId(), 111), true, output));
        assertTrue(!emitClone(clone, new Vec3(704, 5, 0), 13, null, true, false, output));
        assertEquals(2, output.trails.size());
        assertTrue(emitClone(clone, new Vec3(800, 5, 0), 14, null, true, true, output));
        assertEquals(2, output.trails.size());
        assertTrue(emitClone(clone, new Vec3(801, 5, 0), 15, null, true, true, output));
        assertEquals(new Vec3(800, 5, 0), output.trails.get(2).position());
    }

    /** 水平近但高度大的真实来源也有尾迹；模型高空接管不能让克隆再发第二份。 */
    @Test void loadedHighAltitudeSourceKeepsOneTrailSamplerAcrossCloneHandover()
            throws ReflectiveOperationException {
        var real = projectile("");
        var clone = projectile("");
        clone.setId(real.getId());
        clone.setUUID(real.getUUID());
        clone.readData(new CompoundTag());
        var output = new CapturedOutput();
        sample(real, new Vec3(100, 1000, 0), 10, false, output);
        assertTrue(!emitClone(clone, new Vec3(100, 1000, 0), 10, real, true, true, output));
        sample(real, new Vec3(101, 1000, 0), 11, false, output);
        assertEquals(List.of(new Vec3(100, 1000, 0)), output.trails.stream().map(Submitted::position).toList());
        assertTrue(emitClone(clone, new Vec3(102, 1000, 0), 12, null, true, true, output));
        assertTrue(emitClone(clone, new Vec3(102.5, 1000, 0), 12, null, true, true, output));
        assertEquals(1, output.trails.size());
        assertTrue(emitClone(clone, new Vec3(103, 1000, 0), 13, null, true, true, output));
        assertEquals(new Vec3(102, 1000, 0), output.trails.get(1).position());
        assertTrue(!emitClone(clone, new Vec3(104, 1000, 0), 14, real, true, true, output));
        sample(real, new Vec3(104, 1000, 0), 14, false, output);
        assertEquals(2, output.trails.size());
        sample(real, new Vec3(105, 1000, 0), 15, false, output);
        assertEquals(new Vec3(104, 1000, 0), output.trails.get(2).position());
    }

    /** 远距仍只按移动沉积，保留初段数量上限和 trail_enabled 配置。 */
    @Test void distantTrailsKeepMovementConfigurationAndInitialDensityLimits() {
        var shot = projectile(",\"trail_initial_extra_count\":2,\"trail_initial_extra_ticks\":1,\"trail_initial_spread\":0.8");
        var output = new CapturedOutput();
        sample(shot, new Vec3(700, 5, 0), 10, false, output);
        sample(shot, new Vec3(700, 5, 0), 11, false, output);
        assertTrue(output.trails.isEmpty());
        sample(shot, new Vec3(701, 5, 0), 12, false, output);
        assertEquals(3, output.trails.size());
        sample(shot, new Vec3(702, 5, 0), 13, false, output);
        assertEquals(4, output.trails.size());
        var disabled = projectile(",\"trail_enabled\":false");
        var disabledOutput = new CapturedOutput();
        for (long tick = 10; tick <= 14; tick++) sample(disabled, new Vec3(700 + tick, 5, 0), tick, false, disabledOutput);
        assertTrue(disabledOutput.trails.isEmpty());
        assertEquals(3, disabledOutput.bodies.size());
    }

    /** 真实 Tick 的主体照常提交，尾迹必须等待本帧许可，重复渲染不能重复提交。 */
    @Test void realTrailsWaitForCurrentFramePermissionAndSubmitOnce() {
        var world = RVP_ProjectileSimulationBootstrap.environment(ClientLevel.class);
        var real = projectile("");
        var output = new CapturedOutput();
        sampleReal(world, real, new Vec3(700, 5, 0), output);
        assertEquals(1, output.bodies.size());
        assertTrue(output.trails.isEmpty());
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> source == real, false);
        sampleReal(world, real, new Vec3(701, 5, 0), output);
        assertEquals(2, output.bodies.size());
        assertTrue(output.trails.isEmpty());
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> source == real, false);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> source == real, false);
        assertEquals(List.of(new Vec3(700, 5, 0)), output.trails.stream().map(Submitted::position).toList());
    }

    /** 拒绝的真实来源不能借其它来源的远投影新增，也不消耗初段成功尾迹配额。 */
    @Test void rejectedRealFrameBreaksHistoryWithoutConsumingInitialQuota() {
        var world = RVP_ProjectileSimulationBootstrap.environment(ClientLevel.class);
        var real = projectile(",\"trail_initial_extra_count\":2,\"trail_initial_extra_ticks\":1,\"trail_initial_spread\":0.8");
        var output = new CapturedOutput();
        sampleReal(world, real, new Vec3(700, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        sampleReal(world, real, new Vec3(701, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> false, false);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        assertTrue(output.trails.isEmpty());
        sampleReal(world, real, new Vec3(800, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        assertTrue(output.trails.isEmpty());
        sampleReal(world, real, new Vec3(801, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        assertEquals(3, output.trails.size());
        assertEquals(new Vec3(800, 5, 0), output.trails.get(0).position());
        sampleReal(world, real, new Vec3(802, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        assertEquals(4, output.trails.size());
    }

    /** 只拒绝尾迹时不能改变主体的远距降频与闪动样本，恢复许可也不补旧路径。 */
    @Test void deniedRealTrailsPreserveBodySamplingAndFlicker() {
        var world = RVP_ProjectileSimulationBootstrap.environment(ClientLevel.class);
        var real = projectile(",\"body_flicker\":0.5,\"body_flicker_interval_ticks\":4");
        var output = new CapturedOutput();
        for (int tick = 1; tick <= 5; tick++) {
            sampleReal(world, real, new Vec3(700 + tick, 5, 0), output);
            RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> false, false);
        }
        assertEquals(3, output.bodies.size());
        assertEquals(output.bodies.get(0).endScale(), output.bodies.get(1).endScale());
        assertEquals(output.bodies.get(0).endScale(), output.bodies.get(2).endScale());
        assertTrue(output.trails.isEmpty());
        sampleReal(world, real, new Vec3(800, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        assertTrue(output.trails.isEmpty());
        sampleReal(world, real, new Vec3(801, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        assertEquals(List.of(new Vec3(800, 5, 0)), output.trails.stream().map(Submitted::position).toList());
    }

    /** 跳过渲染的真实采样只保留最新一刻，暂停或恢复都不能补出积压长线。 */
    @Test void skippedFramesAndPauseDiscardPendingRealHistory() {
        var world = RVP_ProjectileSimulationBootstrap.environment(ClientLevel.class);
        var real = projectile("");
        var output = new CapturedOutput();
        sampleReal(world, real, new Vec3(700, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        sampleReal(world, real, new Vec3(701, 5, 0), output);
        sampleReal(world, real, new Vec3(900, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        assertEquals(List.of(new Vec3(701, 5, 0)), output.trails.stream().map(Submitted::position).toList());
        sampleReal(world, real, new Vec3(901, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, true);
        RVP_ParticleProjectileEmitter.beginTick(world, true);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        assertEquals(1, output.trails.size());
        sampleReal(world, real, new Vec3(1000, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        sampleReal(world, real, new Vec3(1001, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        assertEquals(List.of(new Vec3(701, 5, 0), new Vec3(1000, 5, 0)),
                output.trails.stream().map(Submitted::position).toList());
    }

    /** 低帧率同帧推进多个 Tick 时仍提交最新历史点，既不永久断尾迹，也不补积压轮次。 */
    @Test void multipleRealTicksPerFrameKeepTheLatestTrailSample() {
        var world = RVP_ProjectileSimulationBootstrap.environment(ClientLevel.class);
        var real = projectile("");
        var output = new CapturedOutput();
        sampleReal(world, real, new Vec3(700, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        sampleReal(world, real, new Vec3(701, 5, 0), output);
        sampleReal(world, real, new Vec3(702, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        sampleReal(world, real, new Vec3(703, 5, 0), output);
        sampleReal(world, real, new Vec3(704, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        assertEquals(List.of(new Vec3(701, 5, 0), new Vec3(703, 5, 0)),
                output.trails.stream().map(Submitted::position).toList());
        assertEquals(3, output.bodies.size());
    }

    /** 帧确认前发生身份、配置或模式变化及世界清理时，待提交尾迹必须作废。 */
    @Test void pendingRealTrailDoesNotSurviveIdentityChangesOrWorldClear() {
        List<Consumer<RVP_BombEntity>> changes = List.of(
                shot -> shot.setUUID(UUID.randomUUID()),
                shot -> shot.setId(shot.getId() + 1),
                shot -> shot.setWeaponId(ResourceLocation.fromNamespaceAndPath("ywzj_rvp", "changed_pending")),
                shot -> RVP_ProjectileSimulationBootstrap.write(RVP_BaseBullet.class, shot, "rvpData", projectile("").getRvpData()),
                shot -> shot.getEntityData().set(RVP_BaseBullet.DATA_PARTICLE_PROJECTILE, false),
                Entity::discard);
        for (var change : changes) {
            RVP_ParticleProjectileEmitter.clear();
            var world = RVP_ProjectileSimulationBootstrap.environment(ClientLevel.class);
            var real = projectile("");
            var output = new CapturedOutput();
            sampleReal(world, real, new Vec3(700, 5, 0), output);
            RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
            sampleReal(world, real, new Vec3(701, 5, 0), output);
            change.accept(real);
            RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
            assertTrue(output.trails.isEmpty());
        }
        RVP_ParticleProjectileEmitter.clear();
        var world = RVP_ProjectileSimulationBootstrap.environment(ClientLevel.class);
        var real = projectile("");
        var output = new CapturedOutput();
        sampleReal(world, real, new Vec3(700, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        sampleReal(world, real, new Vec3(701, 5, 0), output);
        RVP_ParticleProjectileEmitter.clear();
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        assertTrue(output.trails.isEmpty());
    }

    /** 复用真实 START 时钟与 Tick 采样入口，仅用捕获口代替最终粒子工厂。 */
    private static void sampleReal(ClientLevel world, RVP_BaseBullet real, Vec3 position, CapturedOutput output) {
        RVP_ParticleProjectileEmitter.beginTick(world, false);
        RVP_ParticleProjectileEmitter.sample(real, position, RVP_ParticleProjectileEmitter.visualTick(),
                Vec3.ZERO, false, RandomSource.create(721), output, true);
    }

    /** 等待落地的真实尾迹不能提前丢投影；旧门释放后，新门不能把旧远路径重新冻结。 */
    @Test void projectionHoldFollowsTheActualLandingGateAcrossReentry() throws ReflectiveOperationException {
        var world = RVP_ProjectileSimulationBootstrap.environment(ClientLevel.class);
        var real = projectile(",\"trail_lifetime_start_on_landing\":true");
        var output = new CapturedOutput();
        sampleReal(world, real, new Vec3(700, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        retainProjection(real, new Vec3(700, 5, 0), 100);
        sampleReal(world, real, new Vec3(701, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        retainProjection(real, new Vec3(701, 5, 0), 101);
        var oldGate = output.trails.get(0).gate();
        assertTrue(oldGate.shouldPauseLifetime());
        assertEquals(new Vec3(701, 5, 0).length(), retainedDistance(200), .000001);
        RVP_ParticleProjectileEmitter.stopSource(real);
        assertTrue(!oldGate.shouldPauseLifetime());
        assertEquals(new Vec3(701, 5, 0).length(), retainedDistance(200), .000001);
        sampleReal(world, real, new Vec3(100, 5, 0), output);
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> true, false);
        retainProjection(real, new Vec3(100, 5, 0), 201);
        assertTrue(RVP_ParticleProjectileEmitter.trailLifetimeGate(real) != oldGate);
        assertEquals(new Vec3(701, 5, 0).length(), retainedDistance(226), .000001);
        assertEquals(new Vec3(100, 5, 0).length(), retainedDistance(227), .000001);
        assertTrue(!oldGate.shouldPauseLifetime());
        RVP_RemoteAmmoVisualRenderer.clear();
        assertEquals(0, retainedDistance(227));
    }

    /** 跨包接入正式投影保持口，使用实际发射器寿命门，不模拟一套到期规则。 */
    private static void retainProjection(RVP_BaseBullet source, Vec3 position, long gameTick)
            throws ReflectiveOperationException {
        Class<?> entryType = Class.forName(RVP_RemoteAmmoVisualRenderer.class.getName() + "$AmmoRenderEntry");
        var constructor = entryType.getDeclaredConstructor(Entity.class, Vec3.class, boolean.class);
        constructor.setAccessible(true);
        var method = RVP_RemoteAmmoVisualRenderer.class.getDeclaredMethod("retainParticleProjection", entryType, long.class);
        method.setAccessible(true);
        method.invoke(null, constructor.newInstance(source, position, true), gameTick);
    }

    /** 从正式保持窗口读取实际结果，断言历史粒子保留与到期行为。 */
    private static double retainedDistance(long gameTick) throws ReflectiveOperationException {
        var method = RVP_RemoteAmmoVisualRenderer.class.getDeclaredMethod("retainedParticleProjectionDistance", long.class, Vec3.class);
        method.setAccessible(true);
        return (double) method.invoke(null, gameTick, Vec3.ZERO);
    }

    /** 跨包调用正式克隆来源门，再接同一个生产采样提交口；不复制来源选择或发射算法。 */
    private static boolean emitClone(RVP_BaseBullet clone, Vec3 position, long tick, Entity loaded,
                                     boolean authorized, boolean fresh, CapturedOutput output)
            throws ReflectiveOperationException {
        Class<?> entryType = Class.forName(RVP_RemoteAmmoVisualRenderer.class.getName() + "$AmmoRenderEntry");
        var constructor = entryType.getDeclaredConstructor(Entity.class, Vec3.class, boolean.class);
        constructor.setAccessible(true);
        var entry = constructor.newInstance(clone, position, false);
        var emit = RVP_RemoteAmmoVisualRenderer.class.getDeclaredMethod("emitParticleClone", entryType,
                Entity.class, boolean.class, boolean.class, BiConsumer.class);
        emit.setAccessible(true);
        BiConsumer<RVP_BaseBullet, Vec3> submit = (shot, frozenPosition) -> sample(shot, frozenPosition, tick, false, output);
        return (boolean) emit.invoke(null, entry, loaded, authorized, fresh, submit);
    }

    /** 首次及静止采样不补线；仅成功移动尾迹消耗初段附加点配额。 */
    @Test void stationaryTicksAndFirstSamplePreserveInitialExtraQuotaAndAppearance() {
        var shot = projectile(",\"trail_initial_extra_count\":2,\"trail_initial_extra_ticks\":1,\"trail_initial_spread\":0.8,"
                + "\"body_scale\":0.6,\"body_start_scale\":0.1,\"body_color\":\"#112233\",\"body_end_color\":\"#445566\","
                + "\"body_lifetime_ticks\":4,\"trail_lifetime_start_on_landing\":true,\"trail_hot_phase_ticks\":4");
        var output = new CapturedOutput();
        sample(shot, new Vec3(10, 5, 0), 10, false, output);
        sample(shot, new Vec3(10, 5, 0), 11, false, output);
        assertTrue(output.trails.isEmpty());
        sample(shot, new Vec3(11, 5, 0), 12, false, output);
        assertEquals(3, output.trails.size());
        sample(shot, new Vec3(12, 5, 0), 13, false, output);
        assertEquals(4, output.trails.size());
        var body = output.bodies.get(0);
        assertEquals(.1F, body.startScale(), .000001);
        assertEquals(.6F, body.endScale(), .000001);
        assertEquals(0x112233, body.data().getBodyColorRgb());
        assertEquals(0x445566, body.data().getBodyEndColorRgb());
        assertEquals(4, body.data().getBodyLifetimeTicks());
        assertTrue(output.trails.stream().allMatch(s -> s.gate() == output.trails.get(0).gate()));
        assertTrue(output.trails.get(0).gate().shouldPauseLifetime());
        // 只提供落地状态；L1 不触发需要真实世界的支撑方块碰撞查询。
        RVP_ProjectileSimulationBootstrap.write(Entity.class, shot, "onGround", true);
        assertTrue(!output.trails.get(0).gate().shouldPauseLifetime());
    }

    /** 真实 START 入口在暂停时不推进，恢复及新世界重新播种，不重放历史。 */
    @Test void productionClockPausesAndClearsAcrossWorldsAndExit() {
        var world = RVP_ProjectileSimulationBootstrap.environment(ClientLevel.class);
        var otherWorld = RVP_ProjectileSimulationBootstrap.environment(ClientLevel.class);
        var shot = projectile("");
        var output = new CapturedOutput();
        RVP_ParticleProjectileEmitter.beginTick(world, false);
        assertEquals(1, RVP_ParticleProjectileEmitter.visualTick());
        sample(shot, new Vec3(10, 5, 0), RVP_ParticleProjectileEmitter.visualTick(), false, output);
        for (int tick = 0; tick < 20; tick++) RVP_ParticleProjectileEmitter.beginTick(world, true);
        assertEquals(1, RVP_ParticleProjectileEmitter.visualTick());
        RVP_ParticleProjectileEmitter.beginTick(world, false);
        sample(shot, new Vec3(100, 5, 0), RVP_ParticleProjectileEmitter.visualTick(), false, output);
        assertEquals(2, output.bodies.size());
        assertTrue(output.trails.isEmpty());
        RVP_ParticleProjectileEmitter.beginTick(otherWorld, false);
        assertEquals(1, RVP_ParticleProjectileEmitter.visualTick());
        sample(shot, new Vec3(300, 5, 0), RVP_ParticleProjectileEmitter.visualTick(), false, output);
        assertEquals(3, output.bodies.size());
        assertTrue(output.trails.isEmpty());
        RVP_ParticleProjectileEmitter.beginTick(null, false);
        assertEquals(0, RVP_ParticleProjectileEmitter.visualTick());
        sample(shot, new Vec3(500, 5, 0), 1, false, output);
        assertEquals(4, output.bodies.size());
        assertTrue(output.trails.isEmpty());
    }

    /** 退出当前帧来源立即断链，即使下一帧在同一视觉刻重入，也不补线或重复主体。 */
    @Test void rejectedSourceKeepsItsClaimAndPermanentlyReleasesOnlyTheOldLifetimeGate() {
        var shot = projectile(",\"trail_lifetime_start_on_landing\":true");
        shot.readData(new CompoundTag());
        var output = new CapturedOutput();
        sample(shot, new Vec3(10, 5, 0), 10, false, output);
        sample(shot, new Vec3(11, 5, 0), 11, false, output);
        var oldGate = output.trails.get(0).gate();
        assertTrue(oldGate.shouldPauseLifetime());
        RVP_ParticleProjectileEmitter.retainRemoteSources(Set.of());
        assertTrue(!oldGate.shouldPauseLifetime());
        sample(shot, new Vec3(100, 5, 0), 11, false, output);
        assertEquals(2, output.bodies.size());
        sample(shot, new Vec3(101, 5, 0), 12, false, output);
        assertEquals(1, output.trails.size());
        sample(shot, new Vec3(102, 5, 0), 13, false, output);
        var newGate = output.trails.get(1).gate();
        assertTrue(newGate != oldGate && newGate.shouldPauseLifetime());
        assertTrue(!oldGate.shouldPauseLifetime());
    }

    /** t11 第一帧失效、同刻恢复：采样没有缺刻也必须断旧路径。 */
    @Test void explicitSourceRejectionBeforeSamplingBreaksTheNextHistoryPoint() {
        var shot = projectile("");
        var output = new CapturedOutput();
        sample(shot, new Vec3(10, 5, 0), 10, false, output);
        RVP_ParticleProjectileEmitter.stopSource(shot);
        sample(shot, new Vec3(200, 5, 0), 11, false, output);
        assertTrue(output.trails.isEmpty());
        sample(shot, new Vec3(201, 5, 0), 12, false, output);
        assertEquals(List.of(new Vec3(200, 5, 0)), output.trails.stream().map(Submitted::position).toList());
    }

    /** 没有模型的原实体不受远程名单支配；实际卸载后克隆再独立接管。 */
    @Test void retainingRemoteSourcesDoesNotStopARealEntity() {
        var shot = projectile(",\"trail_lifetime_start_on_landing\":true");
        var output = new CapturedOutput();
        sample(shot, new Vec3(10, 5, 0), 10, false, output);
        RVP_ParticleProjectileEmitter.retainRemoteSources(Set.of());
        sample(shot, new Vec3(11, 5, 0), 11, false, output);
        assertEquals(1, output.trails.size());
        assertTrue(output.trails.get(0).gate().shouldPauseLifetime());
    }

    /** 闪动样本仍按配置跨刻保持，静止时水平闪动不沉积假路径。 */
    @Test void flickerAndConfiguredBodySamplingUseTheVisualClock() {
        var shot = projectile(",\"body_flicker\":0.5,\"body_horizontal_flicker\":1,\"body_flicker_interval_ticks\":4");
        var output = new CapturedOutput();
        for (long tick = 10; tick < 15; tick++) sample(shot, new Vec3(10, 5, 0), tick, false, output);
        for (int index = 1; index < 4; index++) {
            assertEquals(output.bodies.get(0).endScale(), output.bodies.get(index).endScale());
        }
        assertTrue(output.bodies.get(4).endScale() != output.bodies.get(0).endScale());
        double targetX = (output.bodies.get(0).position().x - 10) / .15625;
        assertEquals(10 + targetX * .5, output.bodies.get(1).position().x, .000001);
        assertEquals(10 + targetX, output.bodies.get(3).position().x, .000001);
        assertTrue(output.trails.isEmpty());
        RVP_ParticleProjectileEmitter.clear();
        shot = projectile(",\"body_sample_interval_ticks\":3");
        output = new CapturedOutput();
        for (long tick = 10; tick <= 15; tick++) sample(shot, new Vec3(10 + tick, 5, 0), tick, false, output);
        assertEquals(3, output.bodies.size());
        assertEquals(5, output.trails.size());
        assertEquals(new Vec3(21, 5, 0), output.trails.get(1).position());
    }

    /** 普通模式、未注册粒子类型和非法位置都不发射；恢复后不连接失效前的点。 */
    @Test void invalidModeTypeAndPositionDoNotEmitOrBridgeHistory() {
        var shot = projectile("");
        var output = new CapturedOutput();
        sample(shot, new Vec3(10, 5, 0), 10, false, output);
        shot.getEntityData().set(RVP_BaseBullet.DATA_PARTICLE_PROJECTILE, false);
        sample(shot, new Vec3(11, 5, 0), 11, false, output);
        shot.getEntityData().set(RVP_BaseBullet.DATA_PARTICLE_PROJECTILE, true);
        sample(shot, new Vec3(200, 5, 0), 11, false, output);
        assertTrue(output.trails.isEmpty());
        RVP_ProjectileSimulationBootstrap.write(RVP_ParticleProjectileData.class,
                shot.getParticleProjectileData(), "particleType", "rvp:unregistered_test");
        sample(shot, new Vec3(201, 5, 0), 12, false, output);
        RVP_ProjectileSimulationBootstrap.write(RVP_ParticleProjectileData.class,
                shot.getParticleProjectileData(), "particleType", "rvp:white_phosphorus");
        sample(shot, new Vec3(300, 5, 0), 12, false, output);
        sample(shot, new Vec3(Double.NaN, 5, 0), 13, false, output);
        sample(shot, new Vec3(400, 5, 0), 13, false, output);
        assertEquals(4, output.bodies.size());
        assertTrue(output.trails.isEmpty());
    }

    /** 同对象改武器/编号或重载配置都重新播种，旧样本不能继承到另一种外观。 */
    @Test void changedWeaponConfigAndIntegerIdRestartSampling() {
        var shot = projectile("");
        var output = new CapturedOutput();
        sample(shot, new Vec3(10, 5, 0), 10, false, output);
        shot.setWeaponId(ResourceLocation.fromNamespaceAndPath("ywzj_rvp", "another_particle"));
        sample(shot, new Vec3(100, 5, 0), 11, false, output);
        shot.setId(shot.getId() + 1);
        sample(shot, new Vec3(200, 5, 0), 12, false, output);
        var reloaded = projectile(",\"body_scale\":0.8");
        RVP_ProjectileSimulationBootstrap.write(RVP_BaseBullet.class, shot, "rvpData", reloaded.getRvpData());
        sample(shot, new Vec3(300, 5, 0), 13, false, output);
        assertTrue(output.trails.isEmpty());
        assertEquals(.8F, output.bodies.get(3).endScale(), .000001);
    }

    /** 只为提交边界提供可重复的真实弹体与类型化配置，不替换生产采样或构造器。 */
    private static RVP_BombEntity projectile(String settings) {
        var level = RVP_ProjectileSimulationLevel.create(-100, null);
        var shot = new RVP_BombEntity(RVP_Entities.RVP_BOMB.get(), level,
                ResourceLocation.fromNamespaceAndPath("ywzj_rvp", "particle_test"));
        var data = GsonUtil.GSON.fromJson("{\"effects_data\":{\"particle_projectile_data\":{"
                + "\"enabled\":true,\"particle_type\":\"rvp:white_phosphorus\",\"body_flicker\":0"
                + settings + "}}}", RVP_WeaponData.class);
        RVP_ProjectileSimulationBootstrap.write(RVP_BaseBullet.class, shot, "rvpData", data);
        shot.getEntityData().set(RVP_BaseBullet.DATA_PARTICLE_PROJECTILE, true);
        return shot;
    }

    /** 调用真正的生产采样；克隆实体不 Tick，所有显示推进都来自显式视觉刻。 */
    private static void sample(RVP_BaseBullet shot, Vec3 position, long tick, boolean paused, CapturedOutput output) {
        RVP_ParticleProjectileEmitter.sample(shot, position, tick, Vec3.ZERO, paused,
                RandomSource.create(721 + tick), output);
    }

    /** 捕获工厂前的提交参数；不创建窗口、粒子引擎或另一套发射算法。 */
    private static final class CapturedOutput implements RVP_ParticleProjectileEmitter.ParticleOutput {
        /** 实际主体提交顺序。 */ private final List<Submitted> bodies = new ArrayList<>();
        /** 实际尾迹及附加点提交顺序。 */ private final List<Submitted> trails = new ArrayList<>();
        @Override public void body(Vec3 position, float startScale, float targetScale, RVP_ParticleProjectileData data) {
            bodies.add(new Submitted(position, startScale, targetScale, data, null));
        }
        @Override public void trail(Vec3 position, float startScale, RVP_ParticleProjectileData data, RVP_TrailLifetimeGate gate) {
            trails.add(new Submitted(position, startScale, data.getTrailEndScale(), data, gate));
        }
    }

    /** @param position 实际提交位置（格） @param startScale 出生倍率 @param endScale 末端倍率
     * @param data 当前类型化外观配置 @param gate 实际共用寿命门 */
    private record Submitted(Vec3 position, float startScale, float endScale,
                             RVP_ParticleProjectileData data, RVP_TrailLifetimeGate gate) { }

    @Test
    void horizontalOffsetSmoothlyReachesTargetWithinConfiguredInterval() {
        double first = RVP_ParticleProjectileEmitter.interpolateHorizontalOffset(0.0D, 1.0D, 1, 4);
        double second = RVP_ParticleProjectileEmitter.interpolateHorizontalOffset(0.0D, 1.0D, 2, 4);
        double third = RVP_ParticleProjectileEmitter.interpolateHorizontalOffset(0.0D, 1.0D, 3, 4);
        double fourth = RVP_ParticleProjectileEmitter.interpolateHorizontalOffset(0.0D, 1.0D, 4, 4);

        assertTrue(first > 0.0D && first < second);
        assertTrue(second < third && third < fourth);
        assertEquals(0.5D, second, 1.0E-9D);
        assertEquals(1.0D, fourth, 1.0E-9D);
    }

    @Test
    void oneTickIntervalPreservesImmediateSamplingBehavior() {
        assertEquals(-0.75D,
                RVP_ParticleProjectileEmitter.interpolateHorizontalOffset(0.5D, -0.75D, 1, 1),
                1.0E-9D);
    }

    @Test
    void zeroStartScaleDisablesGrowthAndLargeStartDoesNotShrinkBody() {
        assertEquals(0.62f,
                RVP_ParticleProjectileEmitter.resolveBodyStartScale(0.0f, 0.62f, 4),
                1.0E-6f);
        assertEquals(0.08f,
                RVP_ParticleProjectileEmitter.resolveBodyStartScale(0.08f, 0.62f, 4),
                1.0E-6f);
        assertEquals(0.20f,
                RVP_ParticleProjectileEmitter.resolveBodyStartScale(0.80f, 0.20f, 4),
                1.0E-6f);
        assertEquals(0.62f,
                RVP_ParticleProjectileEmitter.resolveBodyStartScale(0.08f, 0.62f, 1),
                1.0E-6f);
    }

    @Test
    void trailHotPhaseUsesSmoothFourTickVisualAgeAndCanBeDisabled() {
        assertEquals(0.0f,
                RVP_WhitePhosphorusParticle.resolveTrailHotBlendWeight(0, 0),
                1.0E-6f);
        assertEquals(1.0f,
                RVP_WhitePhosphorusParticle.resolveTrailHotBlendWeight(0, 4),
                1.0E-6f);
        assertEquals(0.5f,
                RVP_WhitePhosphorusParticle.resolveTrailHotBlendWeight(2, 4),
                1.0E-6f);
        assertEquals(0.0f,
                RVP_WhitePhosphorusParticle.resolveTrailHotBlendWeight(4, 4),
                1.0E-6f);
        assertEquals(0.0f,
                RVP_WhitePhosphorusParticle.resolveTrailHotBlendWeight(40, 4),
                1.0E-6f);
    }

    @Test
    void initialTrailDensityStopsAfterTenSuccessfulTicks() {
        int successfulTrailTicks = 0;
        for (int tick = 0; tick < 10; tick++) {
            int extraCount = RVP_ParticleProjectileEmitter.resolveInitialExtraCount(
                    4, 10, 0.8D, successfulTrailTicks);
            assertEquals(4, extraCount);
            assertEquals(5, 1 + extraCount);
            successfulTrailTicks = RVP_ParticleProjectileEmitter.nextSuccessfulTrailTicks(
                    successfulTrailTicks, true);
        }

        assertEquals(0, RVP_ParticleProjectileEmitter.resolveInitialExtraCount(
                4, 10, 0.8D, successfulTrailTicks));
        assertEquals(1, 1 + RVP_ParticleProjectileEmitter.resolveInitialExtraCount(
                4, 10, 0.8D, successfulTrailTicks));
    }

    @Test
    void missingMovementOrInterruptedTrackingDoesNotConsumeInitialTicks() {
        int successfulTrailTicks = 3;
        successfulTrailTicks = RVP_ParticleProjectileEmitter.nextSuccessfulTrailTicks(
                successfulTrailTicks, false);
        successfulTrailTicks = RVP_ParticleProjectileEmitter.nextSuccessfulTrailTicks(
                successfulTrailTicks, false);

        assertEquals(3, successfulTrailTicks);
        assertEquals(4, RVP_ParticleProjectileEmitter.resolveInitialExtraCount(
                4, 10, 0.8D, successfulTrailTicks));
    }

    @Test
    void zeroSpreadReturnsCenterWithoutConsumingRandomNumbers() {
        AtomicInteger randomCalls = new AtomicInteger();
        assertEquals(0, RVP_ParticleProjectileEmitter.resolveInitialExtraCount(
                0, 10, 0.8D, 0));
        assertEquals(0, RVP_ParticleProjectileEmitter.resolveInitialExtraCount(
                4, 0, 0.8D, 0));
        assertEquals(0, RVP_ParticleProjectileEmitter.resolveInitialExtraCount(
                4, 10, 0.0D, 0));
        Vec3 offset = RVP_ParticleProjectileEmitter.sampleUniformSphereOffset(0.0D, () -> {
            randomCalls.incrementAndGet();
            return 0.5D;
        });

        assertEquals(Vec3.ZERO, offset);
        assertEquals(0, randomCalls.get());
    }

    @Test
    void positiveSpreadSamplesUniformSphereVolumeAroundCenter() {
        double spread = 0.8D;
        int sampleCount = 50_000;
        Random random = new Random(0x525650L);
        Vec3 sum = Vec3.ZERO;
        double radiusSum = 0.0D;

        for (int index = 0; index < sampleCount; index++) {
            Vec3 offset = RVP_ParticleProjectileEmitter.sampleUniformSphereOffset(
                    spread, random::nextDouble);
            assertTrue(offset.lengthSqr() <= spread * spread + 1.0E-12D);
            sum = sum.add(offset);
            radiusSum += offset.length();
        }

        Vec3 mean = sum.scale(1.0D / sampleCount);
        assertEquals(0.0D, mean.x, 0.01D);
        assertEquals(0.0D, mean.y, 0.01D);
        assertEquals(0.0D, mean.z, 0.01D);
        assertEquals(spread * 0.75D, radiusSum / sampleCount, 0.01D);
    }
}
