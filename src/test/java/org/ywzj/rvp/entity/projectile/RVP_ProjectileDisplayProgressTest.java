package org.ywzj.rvp.entity.projectile;

import com.google.common.collect.ImmutableList;
import io.netty.buffer.Unpooled;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteAmmoVisualState;
import org.ywzj.rvp.client.state.remotevisibility.RVP_VirtualMissileVisualTimeline;
import org.ywzj.rvp.network.remotevisibility.S2CRemoteAmmoEntitySnapshot;
import org.ywzj.rvp.network.remotevisibility.S2CVirtualMissileVisualSnapshot;
import org.ywzj.rvp.virtualflight.common.RVP_VirtualFlightPhase;
import org.ywzj.rvp.weapon.data.RVP_EffectsData;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.visual.RVP_RocketFlameRuntimeTuning;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.TrackedVehicle;
import org.ywzj.vehicle.entity.weapon.AmmoEntity;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 只给既有数值环境提供本地时间和逻辑端；实体、生成包、NBT 与倍率均调用生产入口。 */
class RVP_ProjectileDisplayProgressTest {
    /** 测试武器身份，不依赖根载具包配置。 */
    private static final ResourceLocation WEAPON = ResourceLocation.fromNamespaceAndPath("ywzj_rvp", "display_progress_test");

    @BeforeAll static void initialize() { RVP_ProjectileSimulationBootstrap.initialize(); }

    @AfterEach void clear() {
        // 调用会话覆盖和授权清理，避免测试互相继承视觉状态。
        RVP_RocketFlameRuntimeTuning.resetAll();
        RVP_ClientRemoteAmmoVisualState.clear();
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void cannonPositionCorrectionIsSpreadAcrossItsTrackingInterval(boolean teleport) throws ReflectiveOperationException {
        var bullet = new RVP_BulletEntity(RVP_Entities.RVP_BULLET.get(), clientWorld(100));
        Vec3 previous = new Vec3(0, 100, 10);
        Vec3 correction = new Vec3(0, 2, 15);
        Vec3 received = previous.add(correction);
        bullet.setPos(previous);
        bullet.setDeltaMovement(0.0, 0.0, 12.0);
        // ClientLevel 在实体 Tick 前同时记录渲染插值和实体查询的上一刻位置。
        bullet.setOldPosAndRot();
        bullet.lerpTo(received.x, received.y, received.z, 0, 0, 1, teleport);

        // 按实体 Tick 的实际顺序调用本体位置校正及 RVP 渲染过渡。
        var applyPacket = AmmoEntity.class.getDeclaredMethod("tickLerp");
        applyPacket.setAccessible(true);
        applyPacket.invoke(bullet);
        var updateCorrection = RVP_BulletEntity.class.getDeclaredMethod("updateClientRenderCorrection");
        updateCorrection.setAccessible(true);
        updateCorrection.invoke(bullet);
        int interval = bullet.getType().updateInterval();
        assertEquals(received, bullet.position());
        assertEquals(0.0, bullet.getPosition(0.5f).add(bullet.getClientRenderCorrection(0.5f))
                .distanceTo(previous.add(correction.scale(0.5 / interval))), 1E-6);

        for (int tick = 1; tick < interval; tick++) updateCorrection.invoke(bullet);
        assertEquals(0.0, bullet.getClientRenderCorrection(1.0f).length(), 1E-6);

        bullet.setOldPosAndRot();
        Vec3 second = received.add(correction);
        bullet.lerpTo(second.x, second.y, second.z, 0, 0, 1, teleport);
        applyPacket.invoke(bullet);
        updateCorrection.invoke(bullet);
        assertTrue(bullet.getClientRenderCorrection(1.0f).lengthSqr() > 0.0);
        bullet.applyBounceVisualState(second, new Vec3(0, 1, 10), 0, 0, 0);
        assertEquals(Vec3.ZERO, bullet.getClientRenderCorrection(0.5f));
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void cannonSpawnExcludesTheLaunchingVehicleEvenBeforeItIsTracked(boolean vehicleTracked) {
        var server = RVP_ProjectileSimulationLevel.create(0, null);
        var client = clientWorld(100);
        var sourceVehicle = launchVehicle(41);
        var launcher = launchVehicle(sourceVehicle.getId());
        if (vehicleTracked) client.addObserver(launcher);
        var otherVehicle = launchVehicle(42);
        var data = GsonUtil.GSON.fromJson("""
                {"name":"Cannon spawn test", "collision_data":{"bounce":1,"bounce_on_vehicle":true}}
                """, RVP_WeaponData.class);
        data.setWeaponId(WEAPON);
        var source = new RVP_BulletEntity(RVP_Entities.RVP_BULLET.get(), server, WEAPON);
        source.initFromWeapon(data, RVP_EnumWeaponKind.MACHINEGUN, sourceVehicle, null, new Vec3(0, 100, 0),
                new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, 12));
        source.name = Component.literal(data.getName());

        var tracked = new RVP_BulletEntity(RVP_Entities.RVP_BULLET.get(), client);
        var packet = new FriendlyByteBuf(Unpooled.buffer());
        try {
            // 走真实生成包入口，分别验证已解析和未解析发射载具的碰撞筛选。
            source.writeSpawnData(packet);
            tracked.readSpawnData(packet);
            assertEquals(0, packet.readableBytes());
            assertSame(vehicleTracked ? launcher : null, tracked.getShooterVehicle());
            assertFalse(tracked.canDamageEntity(launcher));
            assertTrue(tracked.canDamageEntity(otherVehicle));

            // 旧生成包没有末尾的发射载具 ID，旧负载仍应完整解码。
            packet.setIndex(0, packet.writerIndex() - 1);
            var legacy = new RVP_BulletEntity(RVP_Entities.RVP_BULLET.get(), client);
            legacy.readSpawnData(packet);
            assertEquals(0, packet.readableBytes());
            assertEquals(source.getDeltaMovement(), legacy.getDeltaMovement());
        } finally {
            packet.release();
        }
    }

    /** 为碰撞过滤提供载具身份和乘客查询，无需启动车体物理或加载载具包。 */
    private static LaunchVehicle launchVehicle(int id) {
        var vehicle = RVP_ProjectileSimulationBootstrap.environment(LaunchVehicle.class);
        vehicle.setId(id);
        vehicle.setUUID(UUID.randomUUID());
        RVP_ProjectileSimulationBootstrap.write(Entity.class, vehicle, "passengers", ImmutableList.of());
        return vehicle;
    }

    private static final class LaunchVehicle extends TrackedVehicle {
        private LaunchVehicle() { super(null, null); }
        @Override public boolean isAlive() { return true; }
    }

    /** 初段、中段、燃尽及燃尽后都必须在真实实体与普通克隆上得到同一条旧曲线。 */
    @ParameterizedTest
    @CsvSource({"1,0,1", "1.5,0,1.5", "1.6,0,1.6", "1.5,50,1.25", "1.6,20,1.48",
            "1.6,99,1.006", "1.5,100,1", "1.6,101,1"})
    void sameProgressAndPrimaryWindowHaveSameBoost(float boost, int flight, float expected) {
        var source = source(flight);
        var world = clientWorld(100);
        var real = tracked(source, world);
        var clone = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), world);
        // 调用正式 writeData 与现有包编解码，并按生产 load→位置/速度→readData 恢复。
        restore(clone, snapshot(source));
        var effects = effects(boost);
        assertEquals(expected, real.resolveLaunchBoostFactor(effects), 1E-6);
        assertEquals(expected, clone.resolveLaunchBoostFactor(effects), 1E-6);
        assertEquals(flight, clone.getDisplayFlightTickCount());
    }

    @Test void lateTrackingUsesSpawnProgressInsteadOfLocalZero() {
        var source = source(80);
        var real = tracked(source, clientWorld(100));
        assertEquals(0, real.tickCount);
        assertEquals(0, real.getFlightTickCount());
        assertEquals(80, real.getDisplayFlightTickCount());
        assertEquals(1.12F, real.resolveLaunchBoostFactor(effects(1.6F)), 1E-6);
        real.tickCount = 2;
        assertEquals(82, real.getDisplayFlightTickCount());
        assertEquals(1.108F, real.resolveLaunchBoostFactor(effects(1.6F)), 1E-6);
    }

    @Test void cloneQueriesAdvanceOnlyWithLocalTimeAndNeverRunSimulation() {
        var world = clientWorld(100);
        var clone = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), world);
        restore(clone, snapshot(source(40)));
        clone.tickCount = 37;
        var physical = clone.saveWithoutId(new CompoundTag());
        int life = clone.life;
        float damage = clone.damage;
        var position = clone.position();
        var velocity = clone.getDeltaMovement();
        clock(world, 103);
        for (int frame = 0; frame < 20; frame++) {
            assertEquals(43, clone.getDisplayFlightTickCount());
            assertEquals(1.342F, clone.resolveLaunchBoostFactor(effects(1.6F)), 1E-6);
            clone.remoteTick();
        }
        assertEquals(37, clone.tickCount);
        assertEquals(37, clone.getFlightTickCount());
        assertEquals(life, clone.life);
        assertEquals(damage, clone.damage);
        assertEquals(position, clone.position());
        assertEquals(velocity, clone.getDeltaMovement());
        assertEquals(physical, clone.saveWithoutId(new CompoundTag()));
    }

    @Test void handoverAndNewSnapshotsReplaceTheBaseWithoutAddingElapsedTimeTwice() {
        var source = source(40);
        var world = clientWorld(100);
        var real = tracked(source, world);
        real.tickCount = 3;
        source.tickCount = 43;
        clock(world, 103);
        var clone = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), world);
        var packet = snapshot(source);
        restore(clone, packet);
        assertEquals(real.resolveLaunchBoostFactor(effects(1.6F)), clone.resolveLaunchBoostFactor(effects(1.6F)));
        restore(clone, packet);
        assertEquals(43, clone.getDisplayFlightTickCount());
        clock(world, 105);
        assertEquals(45, clone.getDisplayFlightTickCount());
        source.tickCount = 45;
        restore(clone, snapshot(source));
        assertEquals(45, clone.getDisplayFlightTickCount());
        var returned = tracked(source, world);
        assertEquals(returned.resolveLaunchBoostFactor(effects(1.6F)), clone.resolveLaunchBoostFactor(effects(1.6F)));
    }

    @Test void pauseAndMissingPacketsFreezeAtTheExistingFiveTickExtrapolationBoundary() {
        var world = clientWorld(100);
        var clone = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), world);
        restore(clone, snapshot(source(40)));
        for (int pausedFrame = 0; pausedFrame < 10; pausedFrame++) assertEquals(40, clone.getDisplayFlightTickCount());
        clock(world, 101);
        assertEquals(41, clone.getDisplayFlightTickCount());
        clock(world, 105);
        assertEquals(45, clone.getDisplayFlightTickCount());
        clock(world, 106);
        assertEquals(45, clone.getDisplayFlightTickCount());
        clock(world, Long.MAX_VALUE);
        assertEquals(45, clone.getDisplayFlightTickCount(), "断流只能冻结，不能无限推进");
    }

    @Test void invalidOrReversedClockDoesNotReplayBoostAndFreshSamplesCanRecover() {
        var world = clientWorld(100);
        var clone = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), world);
        restore(clone, snapshot(source(40)));
        clock(world, 99);
        assertEquals(1F, clone.resolveLaunchBoostFactor(effects(1.6F)));
        restore(clone, snapshot(source(44)));
        assertEquals(44, clone.getDisplayFlightTickCount());
        clock(world, Long.MIN_VALUE);
        assertEquals(1F, clone.resolveLaunchBoostFactor(effects(1.6F)));
        restore(clone, snapshot(source(44)));
        clock(world, 100);
        assertEquals(1F, clone.resolveLaunchBoostFactor(effects(1.6F)), "无效收包时刻不能建立可推进样本");
        clock(world, Long.MIN_VALUE + 1);
        restore(clone, snapshot(source(44)));
        clock(world, Long.MAX_VALUE);
        assertEquals(1F, clone.resolveLaunchBoostFactor(effects(1.6F)), "long 减法溢出不能重放初段");
    }

    @Test void missingWrongTypeOrNegativeProgressAndUnknownWindowNeverReplayLaunch() {
        var world = clientWorld(100);
        var clone = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), world);
        var data = snapshot(source(40)).data();
        data.remove("displayFlightTick");
        clone.readData(data);
        assertEquals(1F, clone.resolveLaunchBoostFactor(effects(1.6F)));
        data.putString("displayFlightTick", "40");
        clone.readData(data);
        assertEquals(1F, clone.resolveLaunchBoostFactor(effects(1.6F)));
        data.putInt("displayFlightTick", -1);
        clone.readData(data);
        assertEquals(1F, clone.resolveLaunchBoostFactor(effects(1.6F)));
        data.putInt("displayFlightTick", 0);
        for (int end : List.of(-1, 0, Integer.MAX_VALUE)) {
            data.putInt("motorBurnEndTick", end);
            clone.readData(data);
            assertEquals(1F, clone.resolveLaunchBoostFactor(effects(1.6F)));
        }
        data.remove("motorBurnEndTick");
        clone.readData(data);
        assertEquals(1F, clone.resolveLaunchBoostFactor(effects(1.6F)));
        data.putString("motorBurnEndTick", "100");
        clone.readData(data);
        assertEquals(1F, clone.resolveLaunchBoostFactor(effects(1.6F)));
    }

    @Test void runtimeTuningStillOverridesOnlyRocketFlameBoost() {
        var source = source(50);
        var clone = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), clientWorld(100));
        restore(clone, snapshot(source));
        var flame = GsonUtil.GSON.fromJson("""
                {"missile_native_trail_particle_style":"rvp_rocket_flame","missile_native_trail_launch_boost":1.5}
                """, RVP_EffectsData.class);
        assertTrue(flame.isMissileNativeTrailRocketFlame());
        RVP_RocketFlameRuntimeTuning.set(RVP_RocketFlameRuntimeTuning.Parameter.LAUNCH_BOOST, "1.6");
        assertEquals(1.3F, clone.resolveLaunchBoostFactor(flame), 1E-6);
        assertEquals(1.25F, clone.resolveLaunchBoostFactor(effects(1.5F)), 1E-6);
        RVP_RocketFlameRuntimeTuning.reset(RVP_RocketFlameRuntimeTuning.Parameter.LAUNCH_BOOST);
        assertEquals(1.25F, clone.resolveLaunchBoostFactor(flame), 1E-6);
    }

    @Test void primaryBurnoutAndSecondPulseDoNotReuseTheFinalTrailHoldAsPrimaryWindow() {
        var source = source(50);
        source.getEntityData().set(RVP_BaseBullet.DATA_SECOND_PULSE_START_TICK, 150);
        source.getEntityData().set(RVP_BaseBullet.DATA_SECOND_PULSE_BURN_TIME_TICK, 30);
        var real = tracked(source, clientWorld(100));
        real.getEntityData().set(RVP_BaseBullet.DATA_SECOND_PULSE_START_TICK, 150);
        real.getEntityData().set(RVP_BaseBullet.DATA_SECOND_PULSE_BURN_TIME_TICK, 30);
        assertEquals(50, real.ticksUntilCurrentMotorStopsBurning());
        assertEquals(130, real.ticksUntilMotorStopsBurning());
        assertEquals(1.3F, real.resolveLaunchBoostFactor(effects(1.6F)), 1E-6);
        real.tickCount = 60;
        assertFalse(real.isMotorBurningNow(), "一级结束与二脉冲之间不能点火");
        real.tickCount = 110;
        assertTrue(real.isSecondMotorPulseBurningNow());
        assertTrue(real.isMotorBurningNow(), "导弹覆写入口也读取相同显示进度");
        assertEquals(20, real.ticksUntilCurrentMotorStopsBurning());
        assertEquals(1F, real.resolveLaunchBoostFactor(effects(1.6F)));
        source.tickCount = 160;
        var clone = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), clientWorld(100));
        restore(clone, snapshot(source));
        assertEquals(1F, clone.resolveLaunchBoostFactor(effects(1.6F)));
    }

    @Test void visualSampleNeitherGrantsBurningNorChangesAuthoritativeFlightAfterChunkWait() {
        var source = source(60);
        source.getEntityData().set(RVP_BaseBullet.DATA_CHUNK_WAIT_TOTAL, 20);
        var clone = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), clientWorld(100));
        restore(clone, snapshot(source));
        assertEquals(40, clone.getDisplayFlightTickCount(), "发送飞行刻必须扣除区块等待");
        assertFalse(RVP_ClientRemoteAmmoVisualState.containsForTrail(Level.OVERWORLD.location(), clone.getId(), 100));
        assertFalse(RVP_ClientRemoteAmmoVisualState.isMotorBurningForTrail(Level.OVERWORLD.location(), clone.getId(), 100));
        // 服务端即便读取过视觉数据也继续以自己的权威计数为准。
        var serverClone = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), RVP_ProjectileSimulationLevel.create(0, null));
        restore(serverClone, snapshot(source));
        serverClone.tickCount = 30;
        serverClone.getEntityData().set(RVP_BaseBullet.DATA_CHUNK_WAIT_TOTAL, 10);
        assertEquals(20, serverClone.getDisplayFlightTickCount());
        assertEquals(1.48F, serverClone.resolveLaunchBoostFactor(effects(1.6F)), 1E-6);
    }

    @Test void intProgressSaturatesWithoutWrappingBackIntoLaunch() {
        var source = source(Integer.MAX_VALUE - 1);
        var world = clientWorld(100);
        var clone = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), world);
        restore(clone, snapshot(source));
        clock(world, 105);
        assertEquals(Integer.MAX_VALUE, clone.getDisplayFlightTickCount());
        assertEquals(1F, clone.resolveLaunchBoostFactor(effects(1.6F)));
        var real = tracked(source, world);
        real.tickCount = 5;
        assertEquals(Integer.MAX_VALUE, real.getDisplayFlightTickCount());
        assertEquals(1F, real.resolveLaunchBoostFactor(effects(1.6F)));
    }

    @Test void ordinarySamplesCannotOverwriteIndependentVirtualTimeline() {
        var source = source(40);
        var entry = new S2CVirtualMissileVisualSnapshot.Entry(source.getUUID(), source.getId(), WEAPON,
                source.position(), source.getDeltaMovement(), 0, 0, 160,
                RVP_VirtualFlightPhase.VIRTUAL_CRUISE, S2CVirtualMissileVisualSnapshot.MotorPhase.SECOND_PULSE, 20, 30);
        var timeline = new RVP_VirtualMissileVisualTimeline(entry, 1000, 10);
        var pose = timeline.sample(10);
        var clone = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), clientWorld(100));
        restore(clone, snapshot(source));
        source.tickCount = 60;
        restore(clone, snapshot(source));
        assertEquals(pose, timeline.sample(10));
        assertEquals(entry, timeline.latest());
        assertEquals(S2CVirtualMissileVisualSnapshot.MotorPhase.SECOND_PULSE, timeline.motorPhase(10));
        assertEquals(1F, timeline.launchBoostFactor(1.6F, 10));
    }

    /** 使用正常初始化建立权威一级窗口，禁止在接收侧手工注入正确进度。 */
    private static RVP_MissileEntity source(int flight) {
        var data = GsonUtil.GSON.fromJson("""
                {"name":"Display progress test","life":1000,
                 "projectile_data":{"has_rocket_engine":true,"mass":1,"thrust":1,"motor_burn_time":100},
                 "guidance_data":{"guidance_type":"NONE"}}
                """, RVP_WeaponData.class);
        data.setWeaponId(WEAPON);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        var source = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), RVP_ProjectileSimulationLevel.create(0, null), WEAPON);
        source.initFromWeapon(data, RVP_EnumWeaponKind.MISSILE, null, null, new Vec3(1, 100, 3),
                new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, 4));
        // 调用与正常出弹器相同的名称赋值，生成包的父类也需要有效 Component。
        source.name = Component.literal(data.getName());
        source.tickCount = flight;
        return source;
    }

    /** 复用既有世界查询边界，只设置逻辑端和本地时刻，不启动客户端或替换进度算法。 */
    private static RVP_ProjectileSimulationLevel clientWorld(long now) {
        var world = RVP_ProjectileSimulationLevel.create(0, null);
        RVP_ProjectileSimulationBootstrap.write(Level.class, world, "isClientSide", true);
        clock(world, now);
        return world;
    }

    /** 暂停就是不改本地时刻；极值直接送入生产读取，不能在测试里替它钳制。 */
    private static void clock(RVP_ProjectileSimulationLevel world, long now) {
        RVP_ProjectileSimulationBootstrap.write(RVP_ProjectileSimulationLevel.class, world, "observationTick", now);
    }

    /** 真实客户端实体必须经过已有生成包入口，覆盖中途加入追踪。 */
    private static RVP_MissileEntity tracked(RVP_MissileEntity source, Level world) {
        var target = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), world);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            source.writeSpawnData(buffer);
            target.readSpawnData(buffer);
            assertEquals(0, buffer.readableBytes());
            return target;
        } finally { buffer.release(); }
    }

    /** 复用正式 NBT 导出和快照 codec；服务端 buildPacket 组合另由 L2 实际执行。 */
    private static S2CRemoteAmmoEntitySnapshot.Entry snapshot(RVP_BaseBullet source) {
        var data = source.saveWithoutId(new CompoundTag());
        source.writeData(data);
        var packet = new S2CRemoteAmmoEntitySnapshot(Level.OVERWORLD.location(), List.of(
                new S2CRemoteAmmoEntitySnapshot.Entry(source.getId(), EntityType.getKey(source.getType()),
                        source.position(), source.getDeltaMovement(), data)));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            S2CRemoteAmmoEntitySnapshot.encode(packet, buffer);
            return S2CRemoteAmmoEntitySnapshot.decode(buffer).entries().get(0);
        } finally { buffer.release(); }
    }

    /** 与生产接收端相同的组合顺序，覆盖 load 先恢复父类字段的影响。 */
    private static void restore(RVP_BaseBullet clone, S2CRemoteAmmoEntitySnapshot.Entry entry) {
        clone.load(entry.data());
        clone.setId(entry.entityId());
        clone.xo = entry.position().x;
        clone.yo = entry.position().y;
        clone.zo = entry.position().z;
        clone.setPos(entry.position());
        clone.setDeltaMovement(entry.velocity());
        clone.readData(entry.data());
    }

    /** 按当前字段解析真实效果对象，倍率必须由生产曲线计算。 */
    private static RVP_EffectsData effects(float boost) {
        return GsonUtil.GSON.fromJson("{\"missile_native_trail_launch_boost\":" + boost + "}", RVP_EffectsData.class);
    }
}
