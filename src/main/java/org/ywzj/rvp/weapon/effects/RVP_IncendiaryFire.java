package org.ywzj.rvp.weapon.effects;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.util.RVP_NamedVehicleObbs;
import org.ywzj.rvp.weapon.damage.RVP_DamageApplier;
import org.ywzj.rvp.weapon.damage.RVP_HitVehicleListener;
import org.ywzj.rvp.weapon.damage.RVP_VehicleHitboxFactorManager;
import org.ywzj.rvp.weapon.damage.RVP_VehicleHitboxFactorManager.HitboxDamageResult;
import org.ywzj.rvp.weapon.damage.RVP_VehicleHurtScalingHandler;
import org.ywzj.rvp.weapon.data.RVP_DamageFactor;
import org.ywzj.rvp.weapon.data.RVP_IncendiaryData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.util.EntityUtil;
import org.ywzj.vehicle.vehicle.structure.OBB;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/** 由服务端维护的 RVP 燃烧。每个目标只有一份伤害进度，重复点燃可增加着火位置和粒子。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_IncendiaryFire {

    public static final ResourceKey<DamageType> DAMAGE_TYPE = ResourceKey.create(Registries.DAMAGE_TYPE,
            new ResourceLocation(RVP_MOD.MOD_ID, "incendiary"));

    private static final int DAMAGE_INTERVAL = 20;
    private static final int PARTICLE_INTERVAL = 5;
    private static final int MAX_LAYERS_PER_SPOT = 4;
    private static final double PARTICLE_RANGE_SQUARED = 512.0 * 512.0;
    private static final Map<ServerLevel, Map<UUID, Burning>> ACTIVE = new HashMap<>();

    private RVP_IncendiaryFire() {
    }

    /** 从已经通过直击判定的目标开始燃烧。生物无受击盒锚点。 */
    public static void tryIgnite(Entity target, @Nullable Entity shooter, @Nullable Entity direct, RVP_IncendiaryData config,
                                 RVP_DamageFactor damageFactor, @Nullable HitboxDamageResult hitbox,
                                 @Nullable Vec3 segmentStart, @Nullable Vec3 segmentEnd) {
        Burning fire = beginBurn(target, shooter, direct, config, damageFactor);
        if (fire == null) return;
        if (target instanceof AbstractVehicle vehicle && segmentStart != null && segmentEnd != null) {
            String bone = hitbox == null ? null : hitbox.hitBoneName();
            RVP_NamedVehicleObbs.Key key = RVP_NamedVehicleObbs.hitKey(vehicle, bone, segmentStart, segmentEnd);
            fire.vehicleFlames.merge(key, 1, (layers, added) -> Math.min(layers + added, MAX_LAYERS_PER_SPOT));
            if (hitbox != null && bone != null && hitbox.hasActiveModules()) {
                fire.moduleHits.putIfAbsent(bone, new ModuleHit(hitbox, key));
            }
        } else {
            fire.bodyFlames = Math.min(fire.bodyFlames + 1, MAX_LAYERS_PER_SPOT);
        }
    }

    /** 地面接触共用已有燃烧进度，只在新一轮开始时增加车底或生物火焰。 */
    public static boolean tryIgniteFromGround(Entity target, @Nullable Entity shooter, @Nullable Entity direct, RVP_IncendiaryData config,
                                              @Nullable RVP_DamageFactor damageFactor) {
        if (isBurning(target)) return true;
        Burning fire = beginBurn(target, shooter, direct, config, damageFactor);
        if (fire == null) return false;
        if (target instanceof AbstractVehicle) {
            fire.groundFlames = true;
        } else {
            fire.bodyFlames = 1;
        }
        return true;
    }

    @Nullable
    private static Burning beginBurn(Entity target, @Nullable Entity shooter, @Nullable Entity direct, RVP_IncendiaryData config,
                                      @Nullable RVP_DamageFactor damageFactor) {
        if (!(target.level() instanceof ServerLevel level) || cannotBurn(target)
                || config.getDurationTicks() < DAMAGE_INTERVAL || config.getTotalDamage() <= 0f
                || level.getRandom().nextFloat() >= config.getIgniteChance()) {
            return null;
        }
        int pulses = config.getDurationTicks() / DAMAGE_INTERVAL;
        float pulseDamage = RVP_DamageApplier.applyScaled(config.getTotalDamage(), target, damageFactor) / pulses;
        if (!Float.isFinite(pulseDamage) || pulseDamage <= 0f) {
            return null;
        }
        Map<UUID, Burning> fires = ACTIVE.computeIfAbsent(level, key -> new HashMap<>());
        return fires.computeIfAbsent(target.getUUID(), key ->
                new Burning(level.getGameTime(), config.getDurationTicks(), pulseDamage, shooter, direct));
    }

    /** 服务端维修流程用此状态降低当下的工作速度。 */
    public static boolean isBurning(Entity target) {
        if (!(target.level() instanceof ServerLevel level)) {
            return false;
        }
        Map<UUID, Burning> fires = ACTIVE.get(level);
        return fires != null && fires.containsKey(target.getUUID()) && !cannotBurn(target);
    }

    private static boolean cannotBurn(Entity target) {
        return !target.isAlive() || target.isInWater()
                || target.getVehicle() instanceof AbstractVehicle carrier && carrier.isInWater()
                || target instanceof AbstractVehicle vehicle && vehicle.isDestroyed();
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)) {
            return;
        }
        Map<UUID, Burning> fires = ACTIVE.get(level);
        if (fires == null) {
            return;
        }
        long now = level.getGameTime();
        Iterator<Map.Entry<UUID, Burning>> entries = fires.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<UUID, Burning> entry = entries.next();
            Entity target = level.getEntity(entry.getKey());
            Burning fire = entry.getValue();
            if (target == null || cannotBurn(target) || now > fire.startTick + fire.duration) {
                entries.remove();
                continue;
            }
            long age = now - fire.startTick;
            if (age > 0 && age % DAMAGE_INTERVAL == 0) {
                damage(level, target, fire);
            }
            if (age % PARTICLE_INTERVAL == 0 && !cannotBurn(target)) {
                particles(level, target, fire);
            }
            if (age >= fire.duration || cannotBurn(target)) {
                entries.remove();
            }
        }
        if (fires.isEmpty()) {
            ACTIVE.remove(level);
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            ACTIVE.remove(level);
        }
    }

    private static void damage(ServerLevel level, Entity target, Burning fire) {
        DamageSource source = new DamageSource(level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(DAMAGE_TYPE), fire.direct, fire.shooter);
        if (!(target instanceof AbstractVehicle vehicle)) {
            EntityUtil.hurt(source, target, fire.pulseDamage);
            return;
        }
        float healthBefore = vehicle.getHealth();
        RVP_VehicleHurtScalingHandler.hurtFromIncendiaryFire(vehicle, source, fire.pulseDamage);
        float damage = healthBefore - Math.max(0.0f, vehicle.getHealth());
        if (!Float.isFinite(damage) || damage <= 0.0f) {
            return;
        }
        if (!fire.moduleHits.isEmpty()) {
            // 多个受击盒着火时共用一次部件伤害预算，同一骨只结算一次。
            float moduleDamage = fire.pulseDamage / fire.moduleHits.size();
            var hitboxes = RVP_VehicleHitboxFactorManager.INSTANCE;
            for (ModuleHit module : fire.moduleHits.values()) {
                HitboxDamageResult hitbox = module.hitbox();
                if (module.key() != null) {
                    var box = RVP_NamedVehicleObbs.resolve(vehicle, module.key());
                    if (box == null) {
                        continue;
                    }
                    hitbox = hitboxes.resolveHitboxDamage(vehicle, new RVP_NamedVehicleObbs.Hit(box, box.center(), 0));
                }
                hitboxes.tryDestroyBoneModules(vehicle, hitbox, moduleDamage, fire.shooter, true, moduleDamage, source);
            }
        }
        // 调用命中展板出口，地面火场和穿燃弹共用此处的实际扣血。
        RVP_HitVehicleListener.sendBurnDamage(vehicle, fire.shooter, damage);
    }

    private static void particles(ServerLevel level, Entity target, Burning fire) {
        var viewers = level.getPlayers(player -> player.distanceToSqr(target) < PARTICLE_RANGE_SQUARED);
        if (viewers.isEmpty()) {
            return;
        }
        RandomSource random = level.getRandom();
        if (target instanceof AbstractVehicle vehicle) {
            if (fire.groundFlames) {
                // 车底火焰随主碰撞盒转动，无穿透命中时无需挑选损伤部件。
                OBB hull = vehicle.getMainCubeOBB().obb();
                for (int i = 0; i < 3; i++) sendFlame(level, viewers, surfacePoint(hull, random, 1, -1));
            }
            for (var spot : fire.vehicleFlames.entrySet()) {
                var box = RVP_NamedVehicleObbs.resolve(vehicle, spot.getKey());
                OBB obb = spot.getKey() == null ? vehicle.getMainCubeOBB().obb() : box == null ? null : box.obb();
                if (obb == null) {
                    continue;
                }
                for (int i = 0; i < spot.getValue() + 1; i++) {
                    sendFlame(level, viewers, surfacePoint(obb, random));
                }
            }
        } else {
            AABB body = target.getBoundingBox();
            for (int i = 0; i < fire.bodyFlames + 2; i++) {
                Vec3 point = new Vec3(Mth.lerp(random.nextDouble(), body.minX, body.maxX),
                        Mth.lerp(random.nextDouble(), body.minY, body.maxY),
                        Mth.lerp(random.nextDouble(), body.minZ, body.maxZ));
                sendFlame(level, viewers, point);
            }
        }
    }

    private static Vec3 surfacePoint(OBB obb, RandomSource random) {
        return surfacePoint(obb, random, random.nextInt(3), random.nextBoolean() ? 1f : -1f);
    }

    private static Vec3 surfacePoint(OBB obb, RandomSource random, int axis, float side) {
        Vector3f extents = obb.extents();
        Vector3f point = new Vector3f(
                (random.nextFloat() * 2f - 1f) * extents.x,
                (random.nextFloat() * 2f - 1f) * extents.y,
                (random.nextFloat() * 2f - 1f) * extents.z);
        point.setComponent(axis, side * (extents.get(axis) + 0.02f));
        obb.rotation().transform(point);
        return new Vec3(point.add(obb.center()));
    }

    private static void sendFlame(ServerLevel level, Iterable<ServerPlayer> viewers, Vec3 point) {
        for (ServerPlayer player : viewers) {
            level.sendParticles(player, ParticleTypes.FLAME, true, point.x, point.y, point.z,
                    1, 0.0, 0.0, 0.0, 0.0);
        }
    }

    private record ModuleHit(HitboxDamageResult hitbox, @Nullable RVP_NamedVehicleObbs.Key key) {
    }

    private static final class Burning {
        final long startTick;
        final int duration;
        final float pulseDamage;
        @Nullable final Entity shooter;
        /** 与通知接收人分离的首个对局事件，生命周期限于本次持续效果。 */
        @Nullable final Entity direct;
        final Map<RVP_NamedVehicleObbs.Key, Integer> vehicleFlames = new HashMap<>();
        final Map<String, ModuleHit> moduleHits = new HashMap<>();
        int bodyFlames;
        /** 地面接触产生的车底火焰。 */
        boolean groundFlames;

        Burning(long startTick, int duration, float pulseDamage, @Nullable Entity shooter, @Nullable Entity direct) {
            this.startTick = startTick;
            this.duration = duration;
            this.pulseDamage = pulseDamage;
            this.shooter = shooter;
            // 局外保持原有伤害来源，局内保留首次生效时的归属。
            this.direct = org.ywzj.rvp.iff.api.RVP_IffApi.identityOf(direct) == null ? null : direct;
        }
    }
}
