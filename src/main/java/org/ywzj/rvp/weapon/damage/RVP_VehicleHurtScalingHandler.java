package org.ywzj.rvp.weapon.damage;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.physics.RVP_PhysicsOnlyCollisionHelper;
import org.ywzj.rvp.weapon.data.RVP_DamageFactor;
import org.ywzj.rvp.weapon.effects.RVP_ExplosionDamageFactor;
import org.ywzj.vehicle.api.event.VehicleAttackEvent;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.pojo.DefenseStats;
import org.ywzj.vehicle.vehicle.structure.OBB;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 命中箱伤害系数的非 mixin 恢复（替代被删 {@code AbstractVehicleHitboxDamageFactorMixin}）。
 *
 * <p>原 mixin 通过注入 {@code AbstractVehicle.hurt} 实现：HEAD 捕获伤害来源/命中线段 →
 * 物理碰撞过滤 → 距离衰减调制 + 命中箱系数 → INVOKE AFTER 改写最终血量。
 * 本类改用本体公开事件 {@link VehicleAttackEvent}（在 {@code DamageSystem.hurt} 之前触发、
 * 可取消），在事件中：
 * <ol>
 *   <li>物理-only 碰撞过滤（取消事件）；</li>
 *   <li>解析命中箱系数与核心距离衰减倍率；</li>
 *   <li>反推一个"输入伤害量"，使本体 {@code DamageSystem.hurt} 自身缩放后恰好得到期望伤害；</li>
 *   <li>取消原事件并重新调用 {@code vehicle.hurt()}（重入守卫防环），让本体的
 *       音效 / HitVehicleEvent / 死亡逻辑 / markHurt 全部以正确伤害量执行一次。</li>
 * </ol>
 *
 * <p>RVP 弹体/激光在命中时已自行结算命中箱系数，通过 {@link #pushSkip}/{@link #popSkip}
 * 深度计数跳过本类的全局缩放，避免重复应用。
 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_VehicleHurtScalingHandler {

    /** 服务端全局命中箱缩放跳过深度（替代原 mixin 的 per-vehicle 字段）。 */
    private static final Map<UUID, Integer> SKIP_DEPTH = new HashMap<>();
    /** 重入守卫：取消事件后再次调用 vehicle.hurt() 时防止本 handler 重复处理。 */
    private static final Set<Integer> REAPPLY_GUARD = new HashSet<>();

    private RVP_VehicleHurtScalingHandler() {}

    // ─────────────────────────────────────────────────────────────
    // 跳过表（供 RVP 弹体/激光在已自行结算命中箱系数时使用）
    // ─────────────────────────────────────────────────────────────

    public static void pushSkip(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return;
        }
        SKIP_DEPTH.merge(vehicle.getUUID(), 1, Integer::sum);
    }

    public static void popSkip(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return;
        }
        UUID id = vehicle.getUUID();
        Integer depth = SKIP_DEPTH.get(id);
        if (depth == null) {
            return;
        }
        if (depth <= 1) {
            SKIP_DEPTH.remove(id);
        } else {
            SKIP_DEPTH.put(id, depth - 1);
        }
    }

    public static boolean shouldSkip(AbstractVehicle vehicle) {
        return vehicle != null && SKIP_DEPTH.containsKey(vehicle.getUUID());
    }

    // ─────────────────────────────────────────────────────────────
    // 事件处理（服务端）
    // ─────────────────────────────────────────────────────────────

    @SubscribeEvent
    public static void onVehicleAttack(VehicleAttackEvent event) {
        if (event.isCanceled()) {
            return;
        }
        AbstractVehicle self = event.getVehicle();
        if (self == null || self.level().isClientSide()) {
            return;
        }
        // [RVP] §41.7：部件入账改"本段 hurt 实际血量损失"口径——事件时点尚未扣血，
        // 捕获重放前血量，重放后按差值入账（外源 mod 多段 hurt 每段各计各的实际损失，
        // 总和恒等于载具总掉血，杜绝多段/倍率叠加造成的部件超额入账）
        float healthBefore = self.getHealth();
        if (REAPPLY_GUARD.contains(self.getId())) {
            return;
        }
        DamageSource source = event.getSource();
        float amount = event.getAmount();
        if (amount <= 0f) {
            return;
        }
        // [RVP] 辅助设备爆炸损伤·RVP 弹路（2026-09-29 用户定版，§38）：RVP 弹爆炸在
        // shouldSkip 窗口内（无重放），event.getAmount() 即实收伤害；挂在本 guard 之后、
        // shouldSkip 早退之前。本体武器爆炸在下方重放分支按 desiredFinal 入账（重放二次
        // 进入被 REAPPLY_GUARD 挡住，天然防双计）。
        if ("ywzj_vehicle.explosion".equals(source.getMsgId())) {
            Vec3 skipBlastPos = source.getSourcePosition();
            // [RVP] §43（2026-09-30 用户定版）：§41.5 的 !inRvpDamage() 门整体取消——
            // 该窗口同时包住 triggerExplosion 的全部爆炸波及（不只近炸直伤），把 RVP 弹
            // 爆炸的设备入账全部误挡为零（用户实测"爆炸无法降低虚拟血量"根因）。近炸定向
            // 直伤也恢复按爆炸口径入账（"近炸吃 0"定版同步取消），距离衰减随近炸距离生效。
            if (skipBlastPos != null && shouldSkip(self)) {
                RVP_VehicleHitboxFactorManager.INSTANCE.accumulateExplosionEquipmentDamage(
                        self, skipBlastPos, amount, source.getEntity(),
                        RVP_VehicleHitboxFactorManager.peekExplosionRadius(), source);
            }
        }
        if (shouldSkip(self)) {
            return; // RVP 弹体/激光已自行结算命中箱系数
        }

        if ((source.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)
                || "ywzj_vehicle.explosion".equals(source.getMsgId()))
                && (!"ywzj_vehicle.explosion".equals(source.getMsgId())
                || source.getDirectEntity() == null && source.getEntity() == null)) {
            Vec3 center = source.getSourcePosition();
            float multiplier = center == null ? 1F
                    : RVP_VehicleHitboxFactorManager.INSTANCE.resolveHitboxExplosionDamageFactor(self, center);
            if (multiplier != 1F) {
                event.setCanceled(true);
                if (multiplier > 0 && Float.isFinite(amount * multiplier)) {
                    REAPPLY_GUARD.add(self.getId());
                    try { self.hurt(source, amount * multiplier); }
                    finally { REAPPLY_GUARD.remove(self.getId()); }
                }
            }
            // 带爆炸标签的外源伤害也不得吃直击命中箱倍率或直击装甲扣减。
            return;
        }

        Entity direct = source.getDirectEntity();
        Entity attacker = source.getEntity();
        if (direct == null && attacker == null) {
            return;
        }

        Vec3[] segment = resolveSegment(self, direct, attacker);
        if (segment[0] == null) {
            return;
        }

        boolean explosion = "ywzj_vehicle.explosion".equals(source.getMsgId());

        // ── 物理-only 碰撞过滤（只拦非爆炸投射物，与原 mixin 一致）──
        if (!explosion && direct instanceof Projectile
                && !RVP_PhysicsOnlyCollisionHelper.getPhysicsOnlyCubes(self).isEmpty()
                && RVP_PhysicsOnlyCollisionHelper.closestNonPhysicsOnlyHitPosition(self, segment[0], segment[1]) == null
                && RVP_PhysicsOnlyCollisionHelper.closestPhysicsOnlyHitPosition(self, segment[0], segment[1]) != null) {
            event.setCanceled(true);
            return;
        }

        float coreMult = RVP_VehicleHitboxFactorManager.INSTANCE.resolveCoreDistanceScaleMultiplier(self);
        RVP_VehicleHitboxFactorManager.HitboxDamageResult res = null;
        // 受击载具侧爆炸倍率（vehicle_explosion_damage_factor，per-bone + 默认）
        float vehicleExplosionHitboxMult = 1f;
        boolean vehicleExplosionHitboxEnabled = false;
        // 武器侧爆炸倍率（explosion_data.explosion_damage_factor，RVP_ExplosionDamageFactor 窗口）：
        // 2026-10-12 起窗口存倍率表（RVP_DamageFactor），按受击载具 self 的实体类型求值——
        // 数字写法经 adapter 归一为 vehicle_default，语义与旧单值完全一致。
        RVP_DamageFactor weaponExplosionFactorTable = RVP_ExplosionDamageFactor.current();
        float weaponExplosionDamageFactor = weaponExplosionFactorTable == null
                ? 1f
                : weaponExplosionFactorTable.getFactor(self);
        // [RVP] 辅助设备爆炸损伤（§38）：爆心提升到分支外，供下方设备损伤入账复用
        Vec3 explosionPos = null;
        if (explosion) {
            // 受击载具爆炸倍率（2026-09-20 拆分）：vehicle_explosion_damage_factor 按面向爆心的骨块乘算。
            // 爆心从 DamageSource 取（本体 AllDamageTypes.Sources.explosion 存入 position；
            // 注意 DamageSystem.hurt 的 hitPos 在 RVP 弹爆炸时是射手载具位置，不能用作爆心）
            explosionPos = source.getSourcePosition();
            if (explosionPos != null) {
                float m = RVP_VehicleHitboxFactorManager.INSTANCE.resolveVehicleExplosionHitboxDamageFactor(
                        self, explosionPos, self.getBoundingBox().getCenter());
                if (Float.isFinite(m) && Math.abs(m - 1f) > 1.0E-4f) {
                    vehicleExplosionHitboxMult = Math.max(0f, m);
                    vehicleExplosionHitboxEnabled = true;
                }
            }
        } else {
            res = RVP_VehicleHitboxFactorManager.INSTANCE.resolveHitboxDamage(self, segment[0], segment[1]);
        }
        boolean hitboxEnabled = res != null && res.enabled();
        // 调用新增受爆弱点规则；其它现有倍率、装甲和距离衰减仍按原路径结算。
        boolean taggedBlast = explosion || source.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION);
        Vec3 blastCenter = taggedBlast ? source.getSourcePosition() : null;
        float blastWeakpointMult = blastCenter == null ? 1F
                : RVP_VehicleHitboxFactorManager.INSTANCE.resolveHitboxExplosionDamageFactor(self, blastCenter);
        // 无任何覆盖时完全放行（与原 mixin 净效果一致）；爆炸任一侧倍率 ≠1 时进入重放
        if (!hitboxEnabled && !vehicleExplosionHitboxEnabled && weaponExplosionDamageFactor == 1f
                && blastWeakpointMult == 1F
                && (coreMult == 1f || explosion)) {
            // [RVP] 辅助设备爆炸损伤·本体武器无倍率路（§38）：实收 = amount；
            // §43 取消 §41.5 的 inRvpDamage 门（见钩子 1 处注释）
            if (explosion && explosionPos != null) {
                RVP_VehicleHitboxFactorManager.INSTANCE.accumulateExplosionEquipmentDamage(
                        self, explosionPos, amount, source.getEntity(),
                        RVP_VehicleHitboxFactorManager.peekExplosionRadius(), source);
            }
            return;
        }

        float predicted = predictBaseDamage(self, source, amount);
        float coreFalloff = resolveCoreFalloffScale(self, source, amount);
        float hitboxMult = hitboxEnabled ? res.factor() : 1f;
        if (!Float.isFinite(hitboxMult)) {
            return;
        }

        // ── 期望最终伤害（复刻原 mixin INVOKE AFTER 的数学）──
        float deltaAfterCore = predicted;
        if (coreMult != 1f && Float.isFinite(coreFalloff) && Math.abs(coreFalloff) > 1.0E-6f) {
            float deltaNoFalloff = predicted / coreFalloff;
            float effectiveScale = 1f + (coreFalloff - 1f) * coreMult;
            if (Float.isFinite(deltaNoFalloff) && Float.isFinite(effectiveScale)) {
                deltaAfterCore = deltaNoFalloff * effectiveScale;
            }
        }
        // 装甲层：命中箱系数由 applyArmor 按 MCH 不对称顺序施加（此处 deltaAfterCore 尚未乘 hitboxMult）。
        // 爆炸伤害绕过装甲（方案确认项：爆炸不吃 armor_min 扣减，也不吃 armor_max 封顶）；
        // 爆炸倍率按用户语义两侧独立乘算（2026-09-20 拆分）：
        //   武器侧 explosion_damage_factor（窗口值）× 受击载具侧 vehicle_explosion_damage_factor
        //   ——仅载具目标乘算，任一侧 ≠1 时上方已进入重放。
        float desiredFinal = explosion
                ? deltaAfterCore * weaponExplosionDamageFactor * vehicleExplosionHitboxMult
                : applyArmor(self, deltaAfterCore, hitboxMult);
        // 新的 OBB 受爆倍率只乘一次，不进入直击装甲分支、也不因重放再次叠加。
        desiredFinal *= blastWeakpointMult;
        if (explosion && blastWeakpointMult == 0F) {
            event.setCanceled(true);
            return;
        }
        if (!(desiredFinal > 0f) || !Float.isFinite(desiredFinal)) {
            return;
        }

        // ── 反推输入量：本体 DamageSystem 内部会再乘一次自身缩放（predicted/amount）──
        float damageSystemScale = predicted / amount;
        if (!(damageSystemScale > 0f) || !Float.isFinite(damageSystemScale)) {
            return;
        }
        float adjustedAmount = desiredFinal / damageSystemScale;

        // ── 取消原事件并重放，使本体后处理（音效/HitVehicleEvent/死亡/markHurt）以正确伤害执行 ──
        event.setCanceled(true);
        REAPPLY_GUARD.add(self.getId());
        try {
            if (RVP_VehicleHitboxFactorManager.INSTANCE.isArmorConfigured(self)) {
                // 装甲生效 → 屏蔽本体 threshold，避免重放跨分支把伤害钳成 0.1
                hurtWithShieldedThreshold(self, source, adjustedAmount);
            } else {
                self.hurt(source, adjustedAmount);
            }
        } finally {
            REAPPLY_GUARD.remove(self.getId());
        }

        // [RVP] §41.7 入账口径：本段 hurt 的**实际血量损失**（重放前后差值）——
        // 外源 mod 多段武器（SBW 直击两段 forceHurt + 延迟爆炸段）每段各计各的实际损失，
        // 总和恒等于载具总掉血；不再用 desiredFinal（含倍率叠加，多段相加会超额）
        float actualLoss = Math.max(0f, healthBefore - self.getHealth());
        // [RVP] 2026-10-20 原版弹体复伤修复：AbstractArrow（弓箭/三叉戟）的原版契约是
        // "entity.hurt() 返回 true 即 discard"。本 handler 取消原事件后重放扣血，
        // 最外层 hurt 对投射物返回 false → 原版按"没打中"走弹反分支（速度×-0.1 反向）
        // 保留箭体 → 下一 tick 再次命中载具并集 AABB → 再取消再重放 = 每 tick 持续伤害
        // （车顶近似垂直命中的箭会被 -0.1 弹反+重力钉在 AABB 顶面无限振荡）。
        // 此处在确认真实扣血后按原版语义丢弃非穿透箭，恢复"命中即消失"；
        // 穿透箭（pierce>0）由原版 piercingIgnoreEntityIds 天然防同一实体复命中，
        // 保持其继续穿透的原版行为，不在此丢弃。
        if (actualLoss > 0f && source.getDirectEntity() instanceof AbstractArrow arrow
                && arrow.getPierceLevel() <= 0) {
            arrow.discard();
        }
        // [RVP] 辅助设备爆炸损伤·本体武器重放路（§38）：实收 = actualLoss；
        // §43 取消 §41.5 的 inRvpDamage 门（见钩子 1 处注释）
        if (explosion && explosionPos != null && actualLoss > 0f) {
            RVP_VehicleHitboxFactorManager.INSTANCE.accumulateExplosionEquipmentDamage(
                    self, explosionPos, actualLoss, source.getEntity(),
                    RVP_VehicleHitboxFactorManager.peekExplosionRadius(), source);
        }

        // 骨骼模块消耗（ERA 等）；shooter = 伤害源攻击者（部件战果通知用）。
        // [RVP] 2026-09-27 分轨：ERA 按 predicted（模块前伤害，旧平衡）；
        // 其余模块（引擎/炮管/设备累计）2026-09-29 改按 **actualLoss（本段实际血量损失）**
        // 入账——外源多段武器不再超额（见上）。
        if (res != null && actualLoss > 0f) {
            RVP_VehicleHitboxFactorManager.INSTANCE.tryDestroyBoneModules(
                    self, res, predicted, source.getEntity(), true, actualLoss, source);
        }
    }

    // ─────────────────────────────────────────────────────────────
    // 复刻原 mixin 的辅助逻辑
    // ─────────────────────────────────────────────────────────────

    /** 解析命中线段 [start, end]，与原 mixin HEAD 逻辑一致。 */
    private static Vec3[] resolveSegment(AbstractVehicle self, Entity direct, Entity attacker) {
        Vec3 segmentStart = null;
        Vec3 segmentEnd = null;
        Vec3 vehicleCenter = self.getBoundingBox().getCenter();

        if (direct instanceof Projectile projectile) {
            segmentStart = projectile.position();
            Vec3 delta = projectile.getDeltaMovement();
            if (delta.lengthSqr() > 1.0E-8) {
                segmentEnd = segmentStart.add(delta);
            } else {
                Vec3 old = new Vec3(projectile.xOld, projectile.yOld, projectile.zOld);
                if (old.distanceToSqr(segmentStart) > 1.0E-6) {
                    segmentStart = old;
                    segmentEnd = projectile.position();
                }
            }
        }
        if (segmentStart == null && attacker instanceof LivingEntity living) {
            segmentStart = living.getEyePosition();
        }
        if (segmentStart == null && direct instanceof AbstractVehicle ramming) {
            LivingEntity driver = ramming.getDriver();
            if (driver != null) {
                segmentStart = driver.getEyePosition();
            }
        }
        if (segmentStart == null && attacker != null) {
            segmentStart = attacker.position().add(0, attacker.getBbHeight() * 0.5, 0);
        }
        if (segmentStart == null && direct != null) {
            Vec3 end = direct.position();
            Vec3 delta = direct.getDeltaMovement();
            segmentStart = delta.lengthSqr() > 1.0E-8 ? end.subtract(delta) : end;
        }
        if (segmentEnd == null) {
            segmentEnd = vehicleCenter;
        }
        return new Vec3[] {segmentStart, segmentEnd};
    }

    /** 核心距离衰减比例（与原 mixin HEAD 一致；爆炸/非投射物/低于阈值返回 NaN）。 */
    private static float resolveCoreFalloffScale(AbstractVehicle self, DamageSource source, float amount) {
        boolean explosion = "ywzj_vehicle.explosion".equals(source.getMsgId());
        if (explosion) {
            return Float.NaN;
        }
        Entity direct = source.getDirectEntity();
        if (!(direct instanceof Projectile) || amount < effectiveThreshold(self)) {
            return Float.NaN;
        }
        Vec3 hitPos = direct.position();
        Vec3 hitVec = direct.getDeltaMovement();
        if (hitVec.lengthSqr() <= 1.0E-8) {
            return Float.NaN;
        }
        OBB obb = self.getMainCubeOBB().obb();
        Vec3 corePos = self.relativeRotPos(new Vec3(obb.center()), false);
        Vec3 diff = corePos.subtract(hitPos);
        Vec3 cross = diff.cross(hitVec);
        double distanceToCore = cross.length() / hitVec.length();
        double distanceMax = obb.extents().get(obb.extents().maxComponent()) * 2;
        if (!Double.isFinite(distanceMax) || distanceMax == 0d) {
            return Float.NaN;
        }
        double s = (distanceMax - distanceToCore) / distanceMax;
        return Double.isFinite(s) ? (float) s : Float.NaN;
    }

    // ─────────────────────────────────────────────────────────────
    // 装甲（armor_min_damage / armor_max_damage）
    // ─────────────────────────────────────────────────────────────

    /** 与本体 DamageSystem 一致的最低有效伤害（低于此值按 0.1 计）。 */
    public static final float DAMAGE_FLOOR = 0.1f;

    /**
     * 装甲生效时屏蔽本体 {@code damage_threshold}（互斥：两者同时存在时仅装甲生效）。
     * 未配置装甲时原样返回本体阈值，行为与改动前一致。
     */
    public static float effectiveThreshold(AbstractVehicle vehicle) {
        if (vehicle == null || vehicle.defenseStats == null) {
            return 0f;
        }
        return RVP_VehicleHitboxFactorManager.INSTANCE.isArmorConfigured(vehicle)
                ? DAMAGE_FLOOR
                : vehicle.defenseStats.damageThreshold;
    }

    /**
     * 应用载具装甲。{@code dmg} 必须是<b>尚未乘命中箱系数</b>的中间伤害，
     * 命中箱系数由本方法按 MCH 的不对称顺序施加：
     * <pre>
     *   ×hitboxMult(≤1 减伤) → −armor_min → 保底 0.1 → ×hitboxMult(&gt;1 增伤)
     *   → 封顶 armor_max → 再保底 0.1
     * </pre>
     * 未配置装甲时返回 {@code dmg * hitboxMult}，与改动前完全一致。
     */
    public static float applyArmor(AbstractVehicle vehicle, float dmg, float hitboxMult) {
        float mult = Float.isFinite(hitboxMult) ? hitboxMult : 1f;
        if (vehicle == null || !RVP_VehicleHitboxFactorManager.INSTANCE.isArmorConfigured(vehicle)) {
            return dmg * mult;
        }
        dmg = damagePastArmor(vehicle, dmg, mult);
        if (dmg < DAMAGE_FLOOR) {
            dmg = DAMAGE_FLOOR;                             // 不做完全免疫，保底擦伤
        }
        if (mult > 1f) {
            dmg *= mult;                                    // 增伤后乘：扣减量不被放大
        }
        float max = RVP_VehicleHitboxFactorManager.INSTANCE.resolveArmorMaxDamage(vehicle);
        if (max > 0f) {
            dmg = Math.min(dmg, max);                       // 封最终（全部系数算完之后）
        }
        if (dmg < DAMAGE_FLOOR) {
            dmg = DAMAGE_FLOOR;                             // 封顶后仍不低于下限
        }
        return dmg;
    }

    private static float damagePastArmor(AbstractVehicle vehicle, float damage, float hitboxMult) {
        // 减伤系数在扣装甲前生效，增伤系数在扣装甲后生效。
        return damage * Math.min(hitboxMult, 1f)
                - RVP_VehicleHitboxFactorManager.INSTANCE.resolveArmorMinDamage(vehicle);
    }

    /** 判断是否超过装甲阈值，且未抬到擦伤保底时也会带来有效直伤。 */
    public static boolean penetratesArmor(AbstractVehicle vehicle, float damage, float hitboxMult) {
        float mult = Float.isFinite(hitboxMult) ? hitboxMult : 1f;
        if (!RVP_VehicleHitboxFactorManager.INSTANCE.isArmorConfigured(vehicle)) {
            return damage * mult > Math.max(DAMAGE_FLOOR, effectiveThreshold(vehicle));
        }
        return damagePastArmor(vehicle, damage, mult) * Math.max(1f, mult) > DAMAGE_FLOOR;
    }

    /** 持续伤害走原有载具受伤与击毁流程，绕过直击命中箱、装甲与本体无命中点的 0.2 倍系数。 */
    public static void hurtFromIncendiaryFire(AbstractVehicle vehicle, DamageSource source, float damage) {
        float amount = damage / 0.2f;
        if (!Float.isFinite(amount) || amount < DAMAGE_FLOOR) {
            return;
        }
        pushSkip(vehicle);
        try {
            hurtWithShieldedThreshold(vehicle, source, amount);
        } finally {
            popSkip(vehicle);
        }
    }

    /**
     * 在本体重放期间把 threshold 屏蔽为 {@link #DAMAGE_FLOOR}，使本体走
     * {@code amount × scale} 分支，与 {@link #effectiveThreshold} 的预测一致（否则反推会跨分支失真）。
     *
     * <p>{@code AbstractVehicle#defenseStats} 指向的是<b>按载具 ID 全局共享</b>的
     * {@code DefenseStats}（本体 {@code AbstractVehicle:420} 取的是引用、非拷贝），
     * 因此绝不能修改其字段——那会污染所有同类型载具。这里只把<b>本实体</b>的字段
     * 临时指向一个副本，finally 恢复引用；其他实体仍指向共享对象，零污染。
     */
    private static void hurtWithShieldedThreshold(AbstractVehicle self, DamageSource source, float amount) {
        DefenseStats original = self.defenseStats;
        DefenseStats shielded = new DefenseStats();
        shielded.impactMultiplier = original == null ? 0.1f : original.impactMultiplier;
        // damage_transfer_coefficient 目前仅部件级结算读取，载具级副本一并拷贝以防本体后续扩展读取
        shielded.damageTransferCoefficient = original == null ? 1f : original.damageTransferCoefficient;
        shielded.damageThreshold = DAMAGE_FLOOR;
        self.defenseStats = shielded;
        try {
            self.hurt(source, amount);
        } finally {
            self.defenseStats = original;
        }
    }

    // ─────────────────────────────────────────────────────────────
    // RVP 弹体/激光预补偿（pushSkip 跳过全局缩放时，本体 DamageSystem 衰减仍生效）
    // ─────────────────────────────────────────────────────────────

    /**
     * 计算本体 {@link org.ywzj.vehicle.vehicle.DamageSystem#hurt} 会对投射物应用的核心距离衰减系数，
     * 算法与其完全一致（closestHitObbPosition 命中点 → 与主 OBB 核心的距离比例）。
     * 供 RVP 弹体在已自行结算命中箱系数时预补偿；无法计算（无速度/无主OBB）返回 NaN。
     */
    public static float resolveBaseFalloffScale(AbstractVehicle vehicle, Projectile projectile) {
        Vec3 pos = projectile.position();
        Vec3 hitVec = projectile.getDeltaMovement();
        if (hitVec.lengthSqr() <= 1.0E-8) {
            return Float.NaN;
        }
        Vec3 hitPos = VectorUtil.closestHitObbPosition(vehicle, pos, pos.add(hitVec));
        if (hitPos == null) {
            return 0.2f; // 本体 hitPos==null 分支 scale=0.2
        }
        OBB obb = vehicle.getMainCubeOBB().obb();
        Vec3 corePos = vehicle.relativeRotPos(new Vec3(obb.center()), false);
        Vec3 diff = corePos.subtract(hitPos);
        Vec3 cross = diff.cross(hitVec);
        double distanceToCore = cross.length() / hitVec.length();
        double distanceMax = obb.extents().get(obb.extents().maxComponent()) * 2;
        if (!Double.isFinite(distanceMax) || distanceMax == 0d) {
            return Float.NaN;
        }
        double s = (distanceMax - distanceToCore) / distanceMax;
        return Double.isFinite(s) ? (float) s : Float.NaN;
    }

    /**
     * 按核心距离衰减倍率预补偿传入伤害量，使本体 DamageSystem 再次应用衰减后恰好等于期望值：
     * <pre>
     *   amount' = amount / falloff * (1 + (falloff - 1) * coreMult)
     * </pre>
     * coreMult=0 → amount' = amount / falloff（完全抵消衰减，命中点无关伤害）；
     * coreMult=1 → amount' = amount（保持本体原衰减）。
     * 低于 damageThreshold 时本体走 0.1 下限分支不应用衰减，原样返回。
     */
    public static float compensateCoreDistanceFalloff(AbstractVehicle vehicle, float amount, float falloffScale) {
        if (amount < 0.1f || amount < effectiveThreshold(vehicle)) {
            return amount;
        }
        if (!Float.isFinite(falloffScale) || falloffScale <= 1.0E-6f) {
            return amount;
        }
        float coreMult = RVP_VehicleHitboxFactorManager.INSTANCE.resolveCoreDistanceScaleMultiplier(vehicle);
        if (coreMult == 1f) {
            return amount;
        }
        float effectiveScale = 1f + (falloffScale - 1f) * coreMult;
        if (!Float.isFinite(effectiveScale) || effectiveScale <= 1.0E-6f) {
            return amount;
        }
        return amount / falloffScale * effectiveScale;
    }

    /** 预测本体 DamageSystem 对原始伤害量的结算结果（复刻原 mixin rvp$predictBaseDamage）。 */
    private static float predictBaseDamage(AbstractVehicle self, DamageSource source, float amount) {
        float effectiveAmount = amount;
        double scale = 1d;
        boolean explosion = "ywzj_vehicle.explosion".equals(source.getMsgId());
        Entity direct = source.getDirectEntity();
        Vec3 hitPos = null;
        if (direct instanceof Projectile projectile) {
            hitPos = VectorUtil.closestHitObbPosition(
                    self,
                    projectile.position(),
                    projectile.position().add(projectile.getDeltaMovement())
            );
        }
        if (explosion && direct != null) {
            hitPos = direct.position();
        }
        // 阈值必须读 effectiveThreshold（装甲生效时为 DAMAGE_FLOOR）而非本体共享 defenseStats：
        // 否则预测与换引用后的重放条件不一致，反推会在跨分支区间失真（方案 §4.2）
        if (effectiveAmount < 0.1f) {
            effectiveAmount = 0f;
        } else if (effectiveAmount < effectiveThreshold(self)) {
            effectiveAmount = 0.1f;
        } else if (hitPos == null) {
            scale = 0.2d;
        } else if (!explosion && direct != null) {
            Vec3 hitVec = direct.getDeltaMovement();
            if (hitVec.lengthSqr() > 1.0E-8) {
                OBB obb = self.getMainCubeOBB().obb();
                Vec3 corePos = self.relativeRotPos(new Vec3(obb.center()), false);
                Vec3 diff = corePos.subtract(hitPos);
                Vec3 cross = diff.cross(hitVec);
                double distanceToCore = cross.length() / hitVec.length();
                double distanceMax = obb.extents().get(obb.extents().maxComponent()) * 2;
                if (Double.isFinite(distanceMax) && distanceMax != 0d) {
                    scale = (distanceMax - distanceToCore) / distanceMax;
                }
            }
        }
        return effectiveAmount * (float) scale;
    }
}
