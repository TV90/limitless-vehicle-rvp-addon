package org.ywzj.rvp.event;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.ornament.RVP_OrnamentFireworkManager;
import org.ywzj.rvp.uav.RVP_LinkedUavStateTable;
import org.ywzj.rvp.uav.RVP_NativeUavReturnService;
import org.ywzj.rvp.weapon.effects.RVP_ExplosionDamageFactor;
import org.ywzj.rvp.weapon.visual.RVP_AutomaticShockwaveService;
import org.ywzj.rvp.weapon.visual.api.RVP_VisualEffectEvent;
import org.ywzj.vehicle.all.AllConfigs;
import org.ywzj.vehicle.all.AllDamageTypes;
import org.ywzj.vehicle.api.event.VehicleAttackEvent;
import org.ywzj.vehicle.entity.misc.VehiclePart;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 在本体载具击毁爆炸时独立结算在座乘员伤害，并追加自动球形冲击波。
 *
 * <p>本体的击毁爆炸没有公开“爆炸所属载具”字段：它先在
 * {@code AbstractVehicle.hurt()} 中调用 {@code setDestroyed()}，再发布
 * {@link ExplosionEvent.Start}。因此这里先记录本 tick 内进入载具伤害流程的候选车，
 * 再在爆炸事件中用“已击毁 + 爆心就是该车位置”确认具体的击毁爆炸。这样普通武器爆炸
 * 不会因为附近存在残骸而误触发。</p>
 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_DestroyedVehicleExplosionHandler {

    /**
     * @param vehicle 本次受击的完整载具
     * @param source 原始攻击来源，保留发射者和武器信息
     * @param crew 强制离座前的实际乘员，遥控载具不记录操作员
     */
    private record Attack(AbstractVehicle vehicle, DamageSource source, List<Entity> crew) {}

    /**
     * @param attacker 触发击毁的攻击者，环境伤害可为空
     * @param center 本体击毁爆心
     * @param remaining 仍在爆炸范围内、等待拦截本体预发事件的原乘员
     */
    private record PendingBlast(Entity attacker, Vec3 center, List<Entity> remaining) {}

    /** 同车后一次受击覆盖前一次，避免把已经离座的乘员计入击毁。 */
    private static final Map<UUID, Attack> ATTACK_CANDIDATES = new HashMap<>();

    /** 本体随后会对范围内实体预发 LivingHurtEvent，每名原乘员只拦截一次。 */
    private static final Map<AbstractVehicle, PendingBlast> PENDING_BLASTS = new HashMap<>();

    /** 本 tick 识别为被击毁、待 tick 末补发自爆炸药的完整载具。 */
    private static final List<AbstractVehicle> SELF_DESTRUCT_COOK_OFF = new ArrayList<>();

    /** 爆心与载具位置的平方距离容差，覆盖浮点位置传递误差但不扩大判定范围。 */
    private static final double POSITION_TOLERANCE_SQUARED = 1.0E-8D;

    private RVP_DestroyedVehicleExplosionHandler() {
    }

    /**
     * 记录本体即将执行伤害结算的载具，供紧接着发布的击毁爆炸事件做精确匹配。
     *
     * @param event 本体在 {@code DamageSystem.hurt} 前发布的载具受击事件
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onVehicleAttack(VehicleAttackEvent event) {
        // 调用本体事件接口取得受击载具，作为后续识别击毁爆炸的候选对象。
        AbstractVehicle vehicle = event.getVehicle();
        if (vehicle == null) {
            return;
        }
        // 调用本体部件类型判断：脱落 VehiclePart 的局部爆炸不属于完整载具击毁音效。
        if (vehicle instanceof VehiclePart) {
            return;
        }
        // 调用本体世界接口确认只在服务端记录；客户端不会执行权威击毁爆炸。
        if (vehicle.level().isClientSide()) {
            return;
        }
        // 调用本体状态接口排除已经进入残骸态的载具，避免后续普通伤害留下候选。
        if (vehicle.isDestroyed()) {
            return;
        }
        // 复用自爆回传的分类，部署子车即使没有原生 uav 标记也保留回传保护。
        var mode = RVP_NativeUavReturnService.classify(vehicle.uav,
                RVP_LinkedUavStateTable.isDeployableUavInstance(vehicle));
        // 原版乘客表不可变，stopRiding 会替换整张表。
        List<Entity> crew = mode == RVP_NativeUavReturnService.ReturnMode.MANNED ? vehicle.getPassengers() : List.of();
        ATTACK_CANDIDATES.put(vehicle.getUUID(), new Attack(vehicle, event.getSource(), crew));
    }

    /**
     * 在本体爆炸开始时识别击毁爆炸，并追加不受 8 格门槛限制的自动球形冲击波。
     *
     * @param event 本体或 RVP 自维护爆炸发布的爆炸开始事件
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onExplosionStart(ExplosionEvent.Start event) {
        // 调用 Forge 事件接口读取爆炸所属世界，只在服务端发布网络视觉事件。
        if (!(event.getLevel() instanceof ServerLevel serverLevel)) {
            return;
        }

        // 调用本体爆炸接口读取权威爆心；击毁爆炸的爆心就是被击毁载具的实体位置。
        Explosion explosion = event.getExplosion();
        var explosionPosition = explosion.getPosition();
        Attack attack = findDestroyedVehicle(explosionPosition, serverLevel);
        if (attack == null) {
            return;
        }
        AbstractVehicle destroyedVehicle = attack.vehicle();
        // 调用饰品烟花管理器：解析击毁该车的攻击载具，挂有烟花饰品的攻击载具广播一枚小烟花。
        AbstractVehicle fireworkAttacker = RVP_OrnamentFireworkManager.resolveAttackerVehicle(attack.source());
        if (fireworkAttacker != null && fireworkAttacker != destroyedVehicle
                && fireworkAttacker.isAlive() && !fireworkAttacker.isDestroyed() && !fireworkAttacker.isRemoved()) {
            RVP_OrnamentFireworkManager.trigger(fireworkAttacker);
        }
        // 记录携带自爆炸药的击毁载具，延后到 tick 末引爆，避免在本次爆炸事件里嵌套起爆。
        SELF_DESTRUCT_COOK_OFF.add(destroyedVehicle);

        // 调用本体载具接口读取主物理碰撞盒；击毁爆炸半径等于主 cube 纵向长度的一半。
        VehicleCubeOBB mainCube = destroyedVehicle.getMainCubeOBB();
        if (mainCube == null) {
            return;
        }
        float radius = (float) mainCube.depth / 2.0F;
        // 伤害覆盖全部在座乘员，半径只用于识别随后会被本体再次命中的人。
        hurtCrew(serverLevel, attack, explosionPosition, radius);

        // 调用 RVP 载具击毁专用入口，复用地形采样和网络事件构造但跳过 radius >= 8 门槛。
        RVP_VisualEffectEvent automaticShockwave =
                RVP_AutomaticShockwaveService.prepareForVehicleDestruction(
                        serverLevel, explosionPosition, radius);
        // 调用 RVP 自动冲击波服务发布附加效果；击毁爆炸没有主 RVP 冲击波，因此不去重。
        RVP_AutomaticShockwaveService.publish(serverLevel, automaticShockwave, false);
    }

    private static void hurtCrew(ServerLevel level, Attack attack, Vec3 center, float radius) {
        if (attack.crew().isEmpty()) return;
        // 沿用本体击毁爆炸的直接实体和攻击者，BFMC 据此查回车体击毁记录及武器归属。
        DamageSource blast = AllDamageTypes.Sources.explosion(level.registryAccess(), attack.vehicle(),
                attack.source().getEntity(), center);
        // 乘员基础伤害只读本体配置，不能继承击毁这辆车的弹药爆炸倍率。
        float damage = AllConfigs.common.vehicleExplosionHurtPassengerDamage.get().floatValue();
        if (damage > 0) {
            RVP_ExplosionDamageFactor.run(null, () -> {
                for (Entity passenger : attack.crew()) {
                    if (passenger instanceof LivingEntity living && living.isAlive() && living.level() == level) {
                        living.hurt(blast, damage);
                    }
                }
            });
        }
        // 复用本体 VehicleExplosion.hurt 的距离边界，范围外不留标记，避免拦下同刻独立殉爆。
        var remaining = new ArrayList<>(attack.crew());
        remaining.removeIf(p -> p.level() != level || p.position().distanceTo(center) > radius);
        if (!remaining.isEmpty()) {
            PENDING_BLASTS.put(attack.vehicle(), new PendingBlast(blast.getEntity(), center, remaining));
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void skipDuplicateBlast(LivingHurtEvent event) {
        DamageSource source = event.getSource();
        if (event.getEntity().level().isClientSide() || !(source.getDirectEntity() instanceof AbstractVehicle vehicle)
                || !source.is(AllDamageTypes.EXPLOSION)) return;
        // 只拦同车、同攻击者、同爆心的本体预发事件，其他载具连爆和附近步兵仍走原结算。
        PendingBlast pending = PENDING_BLASTS.get(vehicle);
        if (pending != null && source.getEntity() == pending.attacker()
                && pending.center().equals(source.getSourcePosition()) && pending.remaining().remove(event.getEntity())) {
            event.setCanceled(true);
            if (pending.remaining().isEmpty()) PENDING_BLASTS.remove(vehicle);
        }
    }

    /**
     * 在服务端 tick 末清理候选，防止非致命受击记录泄漏到下一个 tick。
     *
     * @param event 服务端 tick 事件
     */
    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        // 击毁爆炸结算完成后再补发自爆炸药；补爆可能连锁击毁附近载具，最多处理 32 轮防扩散。
        for (int pass = 0; pass < 32 && !SELF_DESTRUCT_COOK_OFF.isEmpty(); pass++) {
            List<AbstractVehicle> batch = new ArrayList<>(SELF_DESTRUCT_COOK_OFF);
            SELF_DESTRUCT_COOK_OFF.clear();
            for (AbstractVehicle vehicle : batch) {
                // 调用本项目自爆炸药服务，按该武器战斗部在原位补一次爆炸。
                org.ywzj.rvp.weapon.core.RVP_VehicleSelfDestructService.detonateOnCarrierDestroyed(vehicle);
            }
        }
        SELF_DESTRUCT_COOK_OFF.clear();
        // 清理本 tick 的候选表，避免下一个 tick 的普通爆炸复用旧状态。
        ATTACK_CANDIDATES.clear();
        PENDING_BLASTS.clear();
    }

    /**
     * 从候选表中找出与爆心完全对应、且刚刚进入残骸态的载具。
     *
     * @param explosionPosition 爆炸权威爆心
     * @param serverLevel       当前服务端世界
     * @return 匹配的击毁前快照；没有匹配时返回 {@code null}
     */
    private static Attack findDestroyedVehicle(Vec3 explosionPosition, ServerLevel serverLevel) {
        Iterator<Attack> iterator = ATTACK_CANDIDATES.values().iterator();
        while (iterator.hasNext()) {
            Attack attack = iterator.next();
            AbstractVehicle vehicle = attack.vehicle();
            // 调用本体部件类型判断：只允许完整 AbstractVehicle 进入击毁爆炸声音路径。
            if (vehicle instanceof VehiclePart) {
                iterator.remove();
                continue;
            }
            // 调用本体世界接口限定维度，避免跨维度候选参与当前爆炸匹配。
            if (vehicle.level() != serverLevel) {
                continue;
            }
            // 调用本体状态接口确认这是已经被击毁、即将执行残骸爆炸的载具。
            if (!vehicle.isDestroyed()) {
                continue;
            }
            // 调用本体位置接口核对爆心，避免普通爆炸命中附近残骸时误发冲击波。
            if (vehicle.position().distanceToSqr(explosionPosition) > POSITION_TOLERANCE_SQUARED) {
                continue;
            }
            // 调用本体实体接口移除已消费候选，保证同一次击毁爆炸不会重复追加。
            iterator.remove();
            return attack;
        }
        return null;
    }
}
