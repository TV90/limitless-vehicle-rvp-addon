package org.ywzj.rvp.gametest;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.countermeasure.RVP_CountermeasureDecoyData;
import org.ywzj.rvp.countermeasure.RVP_EnumCountermeasureType;
import org.ywzj.rvp.dircm.RVP_DircmRuntimeManager;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_BulletEntity;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.network.remotevisibility.RVP_RemoteAmmoVisualBroadcastService;
import org.ywzj.rvp.network.remotevisibility.S2CRemoteAmmoEntitySnapshot;
import org.ywzj.rvp.virtualflight.common.RVP_VirtualFlightPhase;
import org.ywzj.rvp.virtualflight.server.RVP_EntityTrajectoryIntegrator;
import org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileSavedData;
import org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileState;
import org.ywzj.rvp.weapon.core.RVP_ProjectileChunkLoadingPolicy;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawnContext;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawner;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.gps.RVP_GPSRadarUplinkManager;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.custom.weapon.VehicleWeaponIndex;
import org.ywzj.vehicle.api.custom.IVehicleWeaponManager;
import org.ywzj.vehicle.util.BulletHitResult;

import static org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind.BOMB;
import static org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind.MISSILE;

/** 在真实服务端的生产入口观察弹体持有的目标和记忆。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_ProjectileStateGameTests {

    @GameTest(template = "empty")
    public static void directBulletIgnoresCooldownButRespectsImmunity(GameTestHelper helper) {
        var level = helper.getLevel();
        var target = helper.spawn(EntityType.COW, 1, 1, 1);
        var id = ResourceLocation.parse("test:cooldown_bullet");
        // 直击伤害低于前一击，避免高伤害突破普通冷却也能通过测试。
        var data = GsonUtil.GSON.fromJson("""
                {"type":"rvp:machinegun","projectile_data":{"velocity":1},"collision_data":{"direct_damage":2}}
                """, RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MACHINEGUN);
        data.setWeaponId(id);
        class Shot extends RVP_BulletEntity {
            Shot() {
                // 使用生产弹体初始化，避免夹具另写一套伤害公式。
                super(RVP_Entities.RVP_BULLET.get(), helper.getLevel(), id);
                initFromWeapon(data, RVP_EnumWeaponKind.MACHINEGUN, null, null, target.position(),
                        new AimRot(0, 0), new Vec3(0, 0, 1));
            }

            void hit() {
                // 通过弹体直击入口命中躯干。
                applyEntityHitDamage(target, new BulletHitResult(target, target.position(), false), false);
            }
        }
        target.hurt(level.damageSources().generic(), 9);
        target.setHealth(target.getMaxHealth());
        int cooldown = target.invulnerableTime;
        helper.assertTrue(cooldown > 10, "未建立前一击的伤害冷却");
        target.setInvulnerable(true);
        // 真实免疫仍应拒伤，原有冷却不能被拒绝的子弹清掉。
        new Shot().hit();
        helper.assertTrue(target.getHealth() == target.getMaxHealth() && target.invulnerableTime == cooldown,
                "免疫目标被扣血或丢失冷却");
        target.setInvulnerable(false);
        // 使用新弹再次直击，伤害小于前一击也应独立扣血。
        new Shot().hit();
        helper.assertTrue(target.getHealth() < target.getMaxHealth() && target.invulnerableTime == 0,
                "前一击的冷却吞掉了机枪弹");
        helper.succeed();
    }
    /** E 批必须从真实弹体经正式 buildPacket 和 codec 导出扣除区块等待后的进度及一级窗口。 */
    @GameTest(template = "empty", batch = "rvp_display_progress")
    public static void displayFlightSnapshotPreservesPrimaryWindow(GameTestHelper helper) throws ReflectiveOperationException {
        var data = GsonUtil.GSON.fromJson("""
                {"life":1000,"projectile_data":{"has_rocket_engine":true,"mass":1,"thrust":1,"motor_burn_time":100},
                 "guidance_data":{"guidance_type":"NONE"}}
                """, RVP_WeaponData.class);
        // 调用正常生成入口建立发动机窗口，发送侧不得用未经等待扣除的实体年龄。
        var shot = spawn(helper, MISSILE, data, helper.absoluteVec(new Vec3(1, 8, 1)), null, null);
        try {
            shot.tickCount = 60;
            // 调用既有运行态恢复入口准备已发生的区块等待，不扩大生产字段可见性。
            var runtime = shot.saveVirtualRuntimeData();
            runtime.putInt("chunkWaitTotal", 20);
            shot.restoreVirtualRuntimeData(runtime);
            var entry = particleSnapshot(helper, shot);
            helper.assertTrue(entry.data().contains("displayFlightTick", 3)
                    && entry.data().getInt("displayFlightTick") == 40
                    && entry.data().contains("motorBurnEndTick", 3)
                    && entry.data().getInt("motorBurnEndTick") == 100,
                    "正式快照未保留飞行进度40或一级燃尽刻100");
            var clone = Objects.requireNonNull((RVP_BaseBullet) shot.getType().create(helper.getLevel()));
            // 调用生产 load→ID/位置/速度→readData 顺序，再观察现有受保护显示入口而不增加 getter。
            readParticleSnapshot(clone, entry);
            var display = RVP_BaseBullet.class.getDeclaredMethod("clientVisualFlightTickCount");
            display.setAccessible(true);
            var end = RVP_BaseBullet.class.getDeclaredField("motorBurnEndTick");
            end.setAccessible(true);
            helper.assertTrue((int) display.invoke(clone) == 40 && end.getInt(clone) == 100,
                    "load 后 readData 未恢复视觉进度与一级窗口");
            helper.assertTrue(clone.tickCount == 0 && clone.getFlightTickCount() == 0,
                    "收包把视觉进度写进了权威飞行计数");
        } finally { shot.discard(); }
        helper.succeed();
    }

    /** E 批读取显示数据和 remoteTick 只能观察真实样本，不能启动克隆的物理或伤害。 */
    @GameTest(template = "empty", batch = "rvp_display_progress")
    public static void displayFlightReadsNeverSimulateClone(GameTestHelper helper) throws ReflectiveOperationException {
        var shot = spawnParticleProjectile(helper, "display_no_simulation", true);
        var victim = helper.spawn(EntityType.PIG, 1, 8, 1);
        try (var weapons = new ParticleWeaponIndexes()) {
            weapons.put(shot.getRvpData());
            shot.tickCount = 80;
            var entry = particleSnapshot(helper, shot);
            var clone = Objects.requireNonNull((RVP_BaseBullet) shot.getType().create(helper.getLevel()));
            readParticleSnapshot(clone, entry);
            clone.tickCount = 37;
            var physical = clone.saveWithoutId(new CompoundTag());
            int flight = clone.getFlightTickCount();
            int life = clone.life;
            float damage = clone.damage;
            float health = victim.getHealth();
            var display = RVP_BaseBullet.class.getDeclaredMethod("clientVisualFlightTickCount");
            display.setAccessible(true);
            for (int frame = 0; frame < 3; frame++) {
                // 直接调用生产显示入口，服务端公开出口仍必须返回权威飞行刻37。
                helper.assertTrue((int) display.invoke(clone) == 80 && clone.getDisplayFlightTickCount() == 37,
                        "视觉样本与服务端权威计数混淆");
                clone.resolveLaunchBoostFactor(shot.getRvpData().getEffectsData());
                clone.remoteTick();
                helper.assertTrue(clone.isParticleProjectileVisual() && clone.tickCount == 37
                        && clone.getFlightTickCount() == flight && clone.life == life && clone.damage == damage
                        && clone.position().equals(entry.position()) && clone.getDeltaMovement().equals(entry.velocity())
                        && clone.saveWithoutId(new CompoundTag()).equals(physical) && victim.getHealth() == health,
                        "显示查询推进了克隆物理、寿命、运动或伤害");
            }
        } finally {
            shot.discard();
            victim.discard();
        }
        helper.succeed();
    }

    /** 真实初始化与正式快照保留纯粒子模式所需身份；服务端不会加载客户端粒子类。 */
    @GameTest(template = "empty", batch = "rvp_particle_clone")
    public static void particleInitializationAndSnapshotIdentity(GameTestHelper helper) throws ReflectiveOperationException {
        for (boolean enabled : List.of(true, false)) {
            // 调用统一生成器，分别以当前类型化配置初始化真实注册炸弹。
            var shot = spawnParticleProjectile(helper, "particle_init_" + enabled, enabled);
            try {
                helper.assertTrue(shot.isParticleProjectileVisual() == enabled, "真实弹体初始化模式错误：" + enabled);
                // 调用正式服务端快照及编解码入口，核对 NBT 保存与 writeData 的组合结果。
                var entry = particleSnapshot(helper, shot);
                helper.assertTrue(entry.entityId() == shot.getId()
                        && entry.entityType().equals(EntityType.getKey(shot.getType()))
                        && entry.data().hasUUID("UUID") && entry.data().getUUID("UUID").equals(shot.getUUID())
                        && entry.data().getString("weaponId").equals(shot.getWeaponId().toString())
                        && entry.position().equals(shot.position()) && entry.velocity().equals(shot.getDeltaMovement()),
                        "正式快照丢失实体身份、武器身份或运动样本");
            } finally {
                shot.discard();
            }
        }
        helper.succeed();
    }

    /** 克隆按实际读取顺序恢复视觉；重复读取不推进物理、飞行计数、碰撞或伤害。 */
    @GameTest(template = "empty", batch = "rvp_particle_clone")
    public static void particleCloneRestoresModeWithoutSimulation(GameTestHelper helper) throws ReflectiveOperationException {
        var shot = spawnParticleProjectile(helper, "particle_clone", true);
        var victim = helper.spawn(EntityType.PIG, 1, 8, 1);
        try (var weapons = new ParticleWeaponIndexes()) {
            // 注入本次场景的内存索引；远程克隆没有 initFromWeapon 持有的配置。
            weapons.put(shot.getRvpData());
            var entry = particleSnapshot(helper, shot);
            var clone = Objects.requireNonNull((RVP_BaseBullet) shot.getType().create(helper.getLevel()));
            // 调用与客户端相同的 load、位置/速度写入、readData 顺序，不入世、不调用物理 Tick。
            readParticleSnapshot(clone, entry);
            helper.assertTrue(clone.isParticleProjectileVisual() && clone.getRvpData() == null
                    && clone.getUUID().equals(shot.getUUID()) && clone.getWeaponId().equals(shot.getWeaponId()),
                    "新建克隆未按武器身份恢复纯粒子模式");
            clone.tickCount = 37;
            int flightTick = clone.getFlightTickCount();
            int life = clone.life;
            float damage = clone.damage;
            float health = victim.getHealth();
            CompoundTag physicalState = clone.saveWithoutId(new CompoundTag());
            for (int read = 0; read < 3; read++) {
                // 调用实际数据读取与轻量 remoteTick，二者只恢复远程状态，不执行权威仿真。
                clone.readData(entry.data());
                clone.remoteTick();
                helper.assertTrue(clone.isParticleProjectileVisual() && clone.tickCount == 37
                        && clone.getFlightTickCount() == flightTick && clone.life == life && clone.damage == damage
                        && clone.position().equals(entry.position()) && clone.getDeltaMovement().equals(entry.velocity())
                        && clone.saveWithoutId(new CompoundTag()).equals(physicalState)
                        && clone.isAlive() && victim.getHealth() == health,
                        "视觉重复读取推进了物理、寿命、弹道、碰撞或伤害");
            }
        } finally {
            victim.discard();
            shot.discard();
        }
        helper.succeed();
    }

    /** 普通模型配置必须主动清理旧 true；不能只给启用配置置位。 */
    @GameTest(template = "empty", batch = "rvp_particle_clone")
    public static void ordinaryCloneClearsParticleMode(GameTestHelper helper) throws ReflectiveOperationException {
        var shot = spawnParticleProjectile(helper, "particle_ordinary", false);
        try (var weapons = new ParticleWeaponIndexes()) {
            // 用普通模型的真实配置供克隆读取，人工置位只模拟上一份视觉状态。
            weapons.put(shot.getRvpData());
            var clone = Objects.requireNonNull((RVP_BaseBullet) shot.getType().create(helper.getLevel()));
            clone.getEntityData().set(RVP_BaseBullet.DATA_PARTICLE_PROJECTILE, true);
            // 调用正式快照与实际克隆读取顺序，确认普通模型不会被残留标记隐藏。
            readParticleSnapshot(clone, particleSnapshot(helper, shot));
            helper.assertTrue(!clone.isParticleProjectileVisual() && !clone.getParticleProjectileData().isEnabled(),
                    "普通模型克隆遗留纯粒子标记");
        } finally {
            shot.discard();
        }
        helper.succeed();
    }

    /** 武器和配置可重复变化；暂缺配置后再次读取必须能恢复，不能保留错误模式。 */
    @GameTest(template = "empty", batch = "rvp_particle_clone")
    public static void particleCloneRefreshesIdentityAndConfiguration(GameTestHelper helper) throws ReflectiveOperationException {
        var shot = spawnParticleProjectile(helper, "particle_reload", true);
        try (var weapons = new ParticleWeaponIndexes()) {
            var enabled = shot.getRvpData();
            var id = enabled.getWeaponId();
            weapons.put(enabled);
            var entry = particleSnapshot(helper, shot);
            var clone = Objects.requireNonNull((RVP_BaseBullet) shot.getType().create(helper.getLevel()));
            // 调用实际克隆读取，先建立 true 模式；随后保持同一 UUID 反复更新身份与配置。
            readParticleSnapshot(clone, entry);
            helper.assertTrue(clone.isParticleProjectileVisual(), "初次读取未恢复纯粒子模式");
            var ordinary = particleConfig("particle_other", false);
            weapons.put(ordinary);
            var changed = entry.data().copy();
            changed.putString("weaponId", ordinary.getWeaponId().toString());
            clone.readData(changed);
            helper.assertTrue(clone.getWeaponId().equals(ordinary.getWeaponId()) && !clone.isParticleProjectileVisual(),
                    "武器身份变化未清理旧模式");
            // 同一武器索引由 false 重新变为 true，沿用真实配置解析入口。
            weapons.put(particleConfig("particle_other", true));
            clone.readData(changed);
            helper.assertTrue(clone.isParticleProjectileVisual(), "配置重新启用后未恢复纯粒子模式");
            weapons.remove(ordinary.getWeaponId());
            clone.readData(changed);
            helper.assertTrue(!clone.isParticleProjectileVisual(), "配置暂缺时仍遗留旧模式");
            weapons.put(enabled);
            clone.readData(entry.data());
            clone.readData(entry.data());
            helper.assertTrue(clone.getWeaponId().equals(id) && clone.isParticleProjectileVisual()
                    && clone.getUUID().equals(shot.getUUID()), "配置恢复或重复读取导致身份/模式错误");
        } finally {
            shot.discard();
        }
        helper.succeed();
    }

    /** 本场景只准备内存配置，不读取或改写根权威载具包。 */
    private static RVP_WeaponData particleConfig(String name, boolean enabled) {
        var data = GsonUtil.GSON.fromJson("""
                {"life":100,"fire_data":{"require_lock":false},"guidance_data":{"guidance_type":"NONE"},
                 "effects_data":{"particle_projectile_data":{"enabled":%s,"particle_type":"rvp:white_phosphorus"}}}
                """.formatted(enabled), RVP_WeaponData.class);
        data.setWeaponId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_" + name));
        data.setWeaponKind(BOMB);
        return data;
    }

    /** 复用本类正常生成入口后赋予场景独立身份，避免覆盖其它测试的索引。 */
    private static RVP_BaseBullet spawnParticleProjectile(GameTestHelper helper, String name, boolean enabled) {
        var data = particleConfig(name, enabled);
        var id = data.getWeaponId();
        var shot = spawn(helper, BOMB, data, helper.absoluteVec(new Vec3(1, 8, 1)), null, null);
        data.setWeaponId(id);
        shot.setWeaponId(id);
        return shot;
    }

    /** 直接调用正式快照生产器及编解码，不在测试里重新拼装一份正确数据。 */
    private static S2CRemoteAmmoEntitySnapshot.Entry particleSnapshot(GameTestHelper helper, RVP_BaseBullet shot)
            throws ReflectiveOperationException {
        var method = RVP_RemoteAmmoVisualBroadcastService.class.getDeclaredMethod("buildPacket", ServerLevel.class, List.class);
        method.setAccessible(true);
        var packet = (S2CRemoteAmmoEntitySnapshot) method.invoke(null, helper.getLevel(), List.of(shot));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            S2CRemoteAmmoEntitySnapshot.encode(packet, buffer);
            return S2CRemoteAmmoEntitySnapshot.decode(buffer).entries().get(0);
        } finally {
            buffer.release();
        }
    }

    /** 顺序与客户端 updateEntity 一致；在真实 ServerLevel 验证公共数据入口的双端安全。 */
    private static void readParticleSnapshot(RVP_BaseBullet clone, S2CRemoteAmmoEntitySnapshot.Entry entry) {
        clone.load(entry.data());
        clone.setId(entry.entityId());
        clone.xo = entry.position().x;
        clone.yo = entry.position().y;
        clone.zo = entry.position().z;
        clone.setPos(entry.position());
        clone.setDeltaMovement(entry.velocity());
        clone.readData(entry.data());
    }

    /** 场景内临时提供真实武器索引，结束时原样归还本体管理器。 */
    private static final class ParticleWeaponIndexes implements AutoCloseable {
        /** 本体公开配置查询入口，与远程弹体解析配置时相同。 */
        private final IVehicleWeaponManager manager = CommonAssetsManager.vehicleWeaponManager();
        /** 本体当前索引字段，只在测试期间替换，不修改加载器。 */
        private final Field field;
        /** 原索引对象，关闭场景时恢复其引用。 */
        private final Map<ResourceLocation, VehicleWeaponIndex<?, ?>> original = manager.getIndexes();
        /** 包含原条目及本场景条目的临时索引。 */
        private final Map<ResourceLocation, VehicleWeaponIndex<?, ?>> indexes = new HashMap<>(original);

        private ParticleWeaponIndexes() throws ReflectiveOperationException {
            field = manager.getClass().getDeclaredField("indexes");
            field.setAccessible(true);
            field.set(manager, indexes);
        }

        /** 按当前 schema 的数据对象替换本场景配置，所有生产读取仍走本体索引。 */
        private void put(RVP_WeaponData data) {
            indexes.put(data.getWeaponId(), new VehicleWeaponIndex<>(data.getWeaponId(), null, data));
        }

        /** 模拟资源暂缺，保留实体和武器身份供后续恢复。 */
        private void remove(ResourceLocation id) {
            indexes.remove(id);
        }

        @Override public void close() throws IllegalAccessException {
            field.set(manager, original);
        }
    }

    @GameTest(template = "empty")
    public static void launchTargetState(GameTestHelper helper) {
        var target = RVP_MissileAlertGameTests.spawnTargetVehicle(helper.getLevel(), helper.absoluteVec(new Vec3(1, 8, 10)));
        var rider = helper.spawn(EntityType.ARMOR_STAND, 1, 8, 10);
        helper.assertTrue(rider.startRiding(target, true), "未建立乘员关系");
        Vec3 center = target.getBoundingBox().getCenter();
        Vec3 point = center.add(3, 2, 4);

        // 同一乘员锁分别走主动指定、IR 快照和炸弹路径。非 GPS 的显式坐标只填空位。
        assertLaunch(helper, spawn(helper, MISSILE, "ARH", rider, point), target, target, center, -1);
        assertLaunch(helper, spawn(helper, MISSILE, "AIR", null, null), null, null, null, -1);
        assertLaunch(helper, spawn(helper, MISSILE, "IR", rider, point), target, null, center, 10);
        assertLaunch(helper, spawn(helper, BOMB, "IR", rider, point), target, null, point, -1);
        assertLaunch(helper, spawn(helper, BOMB, "ARH", rider, null), target, null, null, -1);
        for (String type : new String[]{"SACLOS", "LBR"}) {
            assertLaunch(helper, spawn(helper, MISSILE, type, rider, point), null, null, point, -1);
        }

        // TV 单独指定原乘员，ATV 自主搜索；两者在首刻前都没有普通实体锁。
        for (String type : new String[]{"TV", "ATV"}) {
            var shot = (RVP_MissileEntity) spawn(helper, MISSILE, type, rider, point);
            var tag = new CompoundTag();
            shot.opticalTrack().save(tag);
            helper.assertTrue(type.equals("TV") ? tag.hasUUID("rvp_optical_target")
                    && tag.getUUID("rvp_optical_target").equals(rider.getUUID()) : !tag.hasUUID("rvp_optical_target"),
                    type + " 光学指定身份错误");
            assertLaunch(helper, shot, null, null, point, -1);
        }

        // GPS 主段配 ARH 末段：实体身份与显式 GPS 点同时保留。炸弹的制导点独自应用本发散布。
        var missile = spawn(helper, MISSILE, "GPS", rider, point);
        helper.assertTrue(point.equals(submunitionPoint(missile)), "导弹子弹药未保留原始点");
        assertLaunch(helper, missile, target, target, point, -1);
        var bomb = spawn(helper, BOMB, "GPS", rider, point);
        Vec3 offset = bomb.createVirtualMidcourseSnapshot().gpsTargetOffset();
        helper.assertTrue(offset != null && point.equals(submunitionPoint(bomb)), "炸弹散布或原始点错误");
        assertLaunch(helper, bomb, target, null, point.add(offset), -1);
        rider.discard();
        target.discard();
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "rvp_air_timeout", timeoutTicks = 120)
    public static void airCatchesOnTimeoutTick(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absoluteVec(new Vec3(1, 0, 1));
        Vec3 start = new Vec3(origin.x, level.getMaxBuildHeight() - 16, origin.z);
        var data = GsonUtil.GSON.fromJson("""
                {"life":120,"projectile_data":{"velocity":0.25,"gravity":0,"block_collision_safe_tick":100},
                 "fuse_data":{"entity_collision_safe_tick":100},
                 "guidance_data":{"guidance_type":"AIR","scan_interval_tick":2,"active_radar_activation_range":100,
                 "guidance_target_distance_range":"[[0,64]]","enable_inertial_guidance":true}}
                """, RVP_WeaponData.class);
        var shot = spawn(helper, MISSILE, data, start, null, start.add(0, 0, 50));
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(shot.getFlightTickCount() == 59, "等待第 59 飞行刻");
        }).thenExecute(() -> {
            helper.assertTrue(shot.getTargetEntity() == null && !shot.hasAutonomousSeekerCatch()
                    && shot.getAutonomousSeekerLostTargetTick() == 59, "第 59 刻丢失计时错误");
            // 第 60 刻开始前才在实际飞行方向上放置红外候选，捕获和超时由世界 tick 决定先后。
            var flare = helper.spawn(RVP_Entities.RVP_DECOY.get(), 1, 8, 1);
            flare.initDecoy(RVP_EnumCountermeasureType.FLARE,
                    GsonUtil.GSON.fromJson("{\"gravity\":0}", RVP_CountermeasureDecoyData.class));
            flare.setPos(shot.position().add(shot.getDeltaMovement().normalize().scale(12)));
            helper.runAfterDelay(1, () -> {
                helper.assertTrue(shot.isAlive() && shot.getFlightTickCount() == 60 && shot.getTargetEntity() == flare
                        && shot.hasAutonomousSeekerCatch() && shot.getAutonomousSeekerLostTargetTick() == 0,
                        "第 60 刻未在超时前捕获：" + shot.getFlightTickCount() + "/" + shot.getAutonomousSeekerLostTargetTick());
                flare.discard();
                shot.discard();
                helper.succeed();
            });
        });
    }

    @GameTest(template = "empty", batch = "rvp_dircm_state")
    public static void dircmChannelClearsLaunchTargets(GameTestHelper helper) {
        var level = helper.getLevel();
        var source = RVP_MissileAlertGameTests.spawnTargetVehicle(level, helper.absoluteVec(new Vec3(1, 8, 5)));
        source.setVehicleId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_dircm"));
        helper.assertTrue(CommonAssetsManager.vehicleDataManager().getVehicleData(source.getVehicleId()).isPresent(),
                "本体未加载 DIRCM 测试车配置");
        source.setPower(100);
        var driver = new NoticePlayer(level, "dircm_driver");
        var shooter = new NoticePlayer(level, "dircm_shooter");
        RVP_TestDriver.seat(source).setOwner(driver);
        for (String type : List.of("IR", "TV", "HITL_TV", "HITL_CLOS_TV")) {
            var shot = (RVP_MissileEntity) spawn(helper, MISSILE, type, source, source.position());
            shot.setOwner(shooter);
            // 让每个分支都有可辨别的当前目标、实时坐标和指定身份；TV 另有发射时的光学锁。
            shot.rvp$setActiveSeekerDesignatedTarget(source);
            shot.setGuidanceTargetPos(source.position());
            int prior = shooter.messages.size();
            boolean hitl = shot.rvp$isHitlActive();
            helper.assertTrue(hitl == type.startsWith("HITL"), type + " 初始会话状态错误");
            // 通过配置的照射通道自行扫描并建立会话，观察通知发出时弹上已经最终生效的状态。
            RVP_DircmRuntimeManager.tick(source);
            helper.assertTrue(shot.dircmJammed && shot.dircmSourceVehicleId == source.getId()
                    && RVP_DircmRuntimeManager.isIrradiating(source.getUUID(), "emitter"), type + " 未建立照射");
            helper.assertTrue(shot.getTargetEntity() == null && !shot.rvp$hasActiveSeekerDesignation(),
                    type + " 旧实体或指定身份仍在");
            boolean optical = type.equals("TV");
            Vec3 ground = new Vec3(shot.getX(), level.getHeight(Heightmap.Types.MOTION_BLOCKING,
                    shot.blockPosition().getX(), shot.blockPosition().getZ()) + 1, shot.getZ());
            Vec3 expected = optical ? null : ground;
            helper.assertTrue(Objects.equals(expected, shot.getTargetPos()) && Objects.equals(expected, shot.getLastGuidancePos()),
                    type + " 生效当刻的最终制导点或记忆错误");
            var tracker = new CompoundTag();
            shot.opticalTrack().save(tracker);
            helper.assertTrue(!tracker.hasUUID("rvp_optical_target") && !tracker.contains("rvp_optical_ground_x"),
                    type + " 残留光学目标");
            int duration = switch (type) { case "IR" -> 0; case "HITL_CLOS_TV" -> 120; default -> 60; };
            helper.assertTrue(shot.dircmHitlTemporary == (duration > 0) && shot.dircmJamRemainTick == duration
                    && shot.dircmSelfDestructTick == (duration == 0 ? 200 : 0)
                    && shot.dircmNoRedesignateTick == (optical ? 0 : 120)
                    && shot.rvp$isHitlActive() == hitl, type + " 干扰时钟或会话被改写");
            helper.assertTrue(shooter.messages.size() == prior + 1
                    && shooter.messages.get(prior).equals(Component.translatable("message.ywzj_rvp.dircm_jammed"))
                    && driver.messages.equals(List.of(Component.translatable("message.ywzj_rvp.dircm_irradiate"))),
                    type + " 建立照射时未通知或驾驶员未节流");
            RVP_DircmRuntimeManager.tick(source);
            helper.assertTrue(shooter.messages.size() == prior + 1 && driver.messages.size() == 1,
                    type + " 维持同一照射时重复通知");
            if (hitl) {
                // 单独推进正常的弹体干扰时钟，核对两个 HITL 分支的最后一刻与剩余禁锁时间。
                for (int tick = 1; tick < duration; tick++) RVP_DircmRuntimeManager.tickJammedProjectile(shot);
                helper.assertTrue(shot.dircmJammed && shot.dircmJamRemainTick == 1
                        && ground.equals(shot.getLastGuidancePos()), type + " 提前清掉地面记忆");
                RVP_DircmRuntimeManager.tickJammedProjectile(shot);
                helper.assertTrue(!shot.dircmJammed && shot.dircmNoRedesignateTick == 120 - duration
                        && shot.getTargetEntity() == null && shot.getTargetPos() == null
                        && shot.getLastGuidancePos() == null && shot.rvp$isHitlActive(), type + " 到期状态错误");
            }
            shot.discard();
        }
        // 非导弹共用基类的清理，对地坐标仍在清理之后写入。
        var bomb = spawn(helper, BOMB, "IR", source, source.position());
        RVP_DircmRuntimeManager.tick(source);
        helper.assertTrue(bomb.dircmJammed && bomb.getTargetEntity() == null && bomb.getTargetPos() != null
                && bomb.getTargetPos().equals(bomb.getLastGuidancePos())
                && !source.position().equals(bomb.getTargetPos()), "炸弹干扰后仍沿用旧锁点");
        bomb.discard();
        source.discard();
        helper.succeed();
    }

    /** 只记录实际送到玩家的动作栏消息。 */
    private static final class NoticePlayer extends FakePlayer {
        /** 按发送顺序保存本次场景的消息。 */
        final List<Component> messages = new ArrayList<>();

        NoticePlayer(ServerLevel level, String name) {
            super(level, new GameProfile(UUID.randomUUID(), name));
        }

        @Override public void displayClientMessage(Component message, boolean actionBar) {
            if (actionBar) messages.add(message);
        }
    }

    @GameTest(template = "empty", batch = "rvp_gps_uplink")
    public static void gpsUplinkWritesNowOrQueuesForNextTick(GameTestHelper helper) throws ReflectiveOperationException {
        var level = helper.getLevel();
        var owner = FakePlayerFactory.getMinecraft(level);
        Vec3 launch = new Vec3(20, 75, 30);
        Vec3 update = new Vec3(17, 83, -51);
        var bomb = spawn(helper, BOMB, "GPS", null, launch);
        bomb.radarUplinkTargeting = true;
        helper.assertTrue(bomb.consumeGPSCruiseVerticalResetPending(), "发射时应允许一次巡航重置");
        // 实体用有发射散布的炸弹，能区分上行真值与再次调用发射点写入。
        provideUplink("updateEntityMissiles", "ENTITY_LAST_UPDATE", bomb.getId(), owner, update);
        helper.assertTrue(update.equals(bomb.getTargetPos()) && update.equals(bomb.getLastGuidancePos())
                && update.equals(submunitionPoint(bomb)) && !bomb.consumeGPSCruiseVerticalResetPending(),
                "实体上行未立即写原始点或重开了巡航重置");
        bomb.discard();

        var shot = (RVP_MissileEntity) spawn(helper, MISSILE, "GPS", null, launch);
        shot.radarUplinkTargeting = true;
        var data = shot.getRvpData();
        var state = new RVP_VirtualMissileState(shot.getUUID(), level.dimension().location(), shot.getWeaponId(),
                owner.getUUID(), null, shot.position(), shot.createVirtualMidcourseSnapshot(), shot.createVirtualMidcourseKinematics(),
                shot.getId(), 0, 0, 0, RVP_EntityTrajectoryIntegrator.ID, RVP_EntityTrajectoryIntegrator.VERSION,
                RVP_VirtualFlightPhase.VIRTUAL_CRUISE, 0, 0, 0, 0);
        state.runtimeData = shot.saveVirtualRuntimeData();
        state.radarUplinkTargeting = shot.radarUplinkTargeting;
        shot.discard();
        var storage = RVP_VirtualMissileSavedData.get(level);
        helper.assertTrue(storage.add(state), "虚拟记录未注册");
        try {
            var cached = RVP_EntityTrajectoryIntegrator.getOrCreateEntity(level, state, data, null, owner);
            provideUplink("updateVirtualMissiles", "VIRTUAL_LAST_UPDATE", state.flightUuid, owner, update);
            // 从服务端 SavedData 存读整条记录，排队时缓存对象仍须保留旧点。
            var loaded = RVP_VirtualMissileSavedData.load(storage.save(new CompoundTag())).get(state.flightUuid);
            helper.assertTrue(loaded != null && loaded.save().getBoolean("guidanceTargetOverridePending")
                    && update.equals(loaded.snapshot.targetPosition()) && launch.equals(cached.getTargetPos())
                    && launch.equals(submunitionPoint(cached)), "虚拟上行提前消费或存档丢失");
            var resumed = RVP_EntityTrajectoryIntegrator.getOrCreateEntity(level, loaded, data, null, owner);
            helper.assertTrue(update.equals(submunitionPoint(resumed)) && loaded.save().getBoolean("guidanceTargetOverridePending"),
                    "重建未补子弹药点或提前消费");
            RVP_EntityTrajectoryIntegrator.step(level, loaded, data, null, owner);
            helper.assertTrue(update.equals(resumed.getTargetPos()) && update.equals(submunitionPoint(resumed))
                    && !loaded.save().getBoolean("guidanceTargetOverridePending"), "首刻未消费排队坐标");
        } finally {
            storage.remove(state.flightUuid);
        }
        helper.succeed();
    }

    /** 直接给管理器本轮坐标与一条已到期的游标，独立验证更新分支。 */
    @SuppressWarnings("unchecked")
    private static void provideUplink(String method, String cursor, Object key, ServerPlayer player, Vec3 point)
            throws ReflectiveOperationException {
        var manager = RVP_GPSRadarUplinkManager.class;
        var field = manager.getDeclaredField(cursor);
        field.setAccessible(true);
        var stamps = (Map<Object, Long>) field.get(null);
        Long previous = stamps.put(key, player.level().getGameTime() - 200);
        try {
            var update = manager.getDeclaredMethod(method, ServerPlayer.class, ServerLevel.class, Vec3.class);
            update.setAccessible(true);
            update.invoke(null, player, player.serverLevel(), point);
        } finally {
            if (previous == null) stamps.remove(key);
            else stamps.put(key, previous);
        }
    }

    /** 发射初值用固定坐标和数据，覆盖当前 schema 的锁、光学与 GPS 分支。 */
    private static RVP_BaseBullet spawn(GameTestHelper helper, RVP_EnumWeaponKind kind, String type,
                                        Entity lock, Vec3 point) {
        String gps = type.equals("GPS") ? """
                ,"gps_spread_radius":4,"terminal_guidance":{"guidance_type":"ARH"}
                """ : "";
        var data = GsonUtil.GSON.fromJson("""
                {"life":100,"fire_data":{"require_lock":false},"submunition_data":{"gps_release_max_distance":20},
                 "guidance_data":{"guidance_type":"%s","scan_interval_tick":5%s}}
                """.formatted(type, gps), RVP_WeaponData.class);
        return spawn(helper, kind, data, helper.absoluteVec(new Vec3(1, 8, 1)), lock, point);
    }

    /** 让统一生成器完成正常初始化和入世，世界逐刻场景可单独指定起点。 */
    private static RVP_BaseBullet spawn(GameTestHelper helper, RVP_EnumWeaponKind kind, RVP_WeaponData data,
                                        Vec3 start, Entity lock, Vec3 point) {
        data.setWeaponKind(kind);
        data.setWeaponId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_projectile_state"));
        var level = helper.getLevel();
        var result = RVP_ProjectileSpawner.spawn(new RVP_ProjectileSpawnContext(level, data, kind, null, null, null,
                null, FakePlayerFactory.getMinecraft(level), start,
                new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, .25), lock, point,
                false, false, null, RVP_ProjectileChunkLoadingPolicy.DEFAULT));
        helper.assertTrue(result.spawned(), "测试弹入世失败：" + result.status());
        return result.projectile();
    }

    /** 从持久化入口读取子弹药的原始坐标，避免为测试增加生产 getter。 */
    private static Vec3 submunitionPoint(RVP_BaseBullet shot) {
        var tag = shot.saveVirtualRuntimeData();
        if (!tag.contains("submunitionGpsTarget")) return null;
        var point = tag.getCompound("submunitionGpsTarget");
        return new Vec3(point.getDouble("x"), point.getDouble("y"), point.getDouble("z"));
    }

    /** 对照当前锁、指定身份、制导点、IR 快照及精确到期刻。 */
    private static void assertLaunch(GameTestHelper helper, RVP_BaseBullet shot, Entity current, Entity designated,
                                     Vec3 point, int grace) {
        String label = shot.getWeaponKind() + "/" + shot.getActiveSourceType();
        helper.assertTrue(shot.getTargetEntity() == current, label + " 当前目标错误");
        if (shot instanceof RVP_MissileEntity missile) {
            helper.assertTrue(missile.rvp$getActiveSeekerDesignatedTargetEntity() == designated
                    && missile.rvp$hasActiveSeekerDesignation() == (designated != null), label + " 指定身份错误");
        }
        helper.assertTrue(Objects.equals(shot.getTargetPos(), point), label + " 目标点错误：" + shot.getTargetPos());
        helper.assertTrue(shot.hasLaunchTargetSnapshot() == (grace >= 0), label + " IR 快照错误");
        helper.assertTrue(shot.createVirtualMidcourseSnapshot().irSeekerGraceUntilTick()
                == (grace < 0 ? Integer.MIN_VALUE : grace), label + " IR 宽限期错误");
        shot.discard();
    }
}
