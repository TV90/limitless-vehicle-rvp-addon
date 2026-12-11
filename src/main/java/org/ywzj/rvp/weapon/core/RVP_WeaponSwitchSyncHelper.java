package org.ywzj.rvp.weapon.core;

import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.mixin.accessor.SwitchableUnitAccessor;
import org.ywzj.rvp.radar.RVP_RadarRoleHelper;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.WeaponBayUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 替代被删 {@code WeaponUnitSetWeaponMixin}（切换武器自动开关弹舱 + 手动覆盖）与
 * {@code WeaponUnitSwitchWeaponMixin}（切换后恢复雷达锁定）的非 mixin 实现。
 *
 * <p>挂载点：{@link RVP_WeaponBase#tick()}，每 tick 每个 RVP 武器调用一次 {@link #tick(WeaponUnit)}。
 * 内部按 unit + tick 去重，保证每个武器站每 tick 只处理一次。</p>
 *
 * <p>与原 mixin 的行为差异（已记录功能丢失表）：</p>
 * <ul>
 *   <li>自动开关弹舱通过 {@code setOnField} 直接写状态字段，绕过 {@code WeaponBayUnit.setOn}
 *       的驾驶员"弹舱：开启/关闭"提示（仅手动 toggle 弹舱时显示文案），
 *       并保留无电源不开关弹舱的语义。</li>
 *   <li>手动覆盖（玩家手动 toggle 弹舱后自动同步暂停）由原 mixin 注入的字段维护；
 *       本实现通过“索引未变但弹舱状态与期望不符”自动推断，语义一致。</li>
 * </ul>
 */
public final class RVP_WeaponSwitchSyncHelper {

    private RVP_WeaponSwitchSyncHelper() {}

    /**
     * unit -> 本 tick 已处理标记（unit 的 vehicle.tickCount）。
     *
     * <p>三张表全部弱键化：WeaponUnit 由载具强引用，载具卸载后不能让静态表继续钉住
     * 旧载具/旧维度；值均为 int/int[]，不反向引用 key，WeakHashMap 语义成立。</p>
     */
    private static final Map<WeaponUnit, Integer> LAST_TICK =
            Collections.synchronizedMap(new WeakHashMap<>());
    /** unit -> 上次同步时的 [primaryIndex, secondaryIndex]。 */
    private static final Map<WeaponUnit, int[]> LAST_INDEX =
            Collections.synchronizedMap(new WeakHashMap<>());
    /** unit -> 手动覆盖激活时的 [primaryIndex, secondaryIndex]（匹配时跳过自动同步）。 */
    private static final Map<WeaponUnit, int[]> MANUAL_OVERRIDE =
            Collections.synchronizedMap(new WeakHashMap<>());

    /** 仅在客户端首次需要关闭导引头时，解析本体模组的私有字段。 */
    private static final class SeekerField {
        private static final @Nullable Field VALUE = find();

        private static @Nullable Field find() {
            try {
                Field field = WeaponUnit.class.getDeclaredField("seekerOn");
                field.setAccessible(true);
                return field;
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                return null;
            }
        }
    }

    /** 世界卸载/停服时显式清空；弱键只负责兜底，不保证立即回收。 */
    public static void clearAll() {
        LAST_TICK.clear();
        LAST_INDEX.clear();
        MANUAL_OVERRIDE.clear();
    }

    public static void tick(WeaponUnit unit) {
        if (unit == null || unit.getVehicle() == null) {
            return;
        }
        int tickCount = unit.getVehicle().tickCount;
        Integer lastTick = LAST_TICK.get(unit);
        if (lastTick != null && lastTick == tickCount) {
            return;
        }
        LAST_TICK.put(unit, tickCount);
        // 选弹也可能只更换同一组内的弹药，主武器槽位索引保持不变。
        syncSeekerOn(unit);

        if (unit.weaponBayUnits.isEmpty()) {
            // 无弹舱分支同样要恢复雷达锁（2026-09-23 修复）：本体切换武器时清空武器站级
            // lockedEntity（WeaponUnit.setCurrentWeaponIndex），而发射门对雷达制导/AIR 弹只读
            // 武器站锁——有弹舱路径每 tick 经 :112 恢复，此处漏调导致 cssa5 机炮切导弹后
            // "雷达仍锁定却拒射导引头未锁定、脱锁复锁才能发射"。restoreRadarLock 三重门
            // （根站 RF / 有锁定雷达 / 目标存活）保证手动脱锁时 no-op，每 tick 调用可自愈
            // 导引头键翻转清锁（toggleSeeker 清 lockedEntity）的场景。
            restoreRadarLock(unit);
            return;
        }

        int primary = unit.getCurrentWeaponIndex();
        int secondary = unit.getCurrentSecondaryWeaponIndex();

        // 手动覆盖激活且索引未变：尊重玩家手动开关，不自动纠正
        int[] override = MANUAL_OVERRIDE.get(unit);
        if (override != null && override[0] == primary && override[1] == secondary) {
            return;
        }

        int[] lastIdx = LAST_INDEX.get(unit);
        if (lastIdx != null && lastIdx[0] == primary && lastIdx[1] == secondary) {
            // 索引未变：若玩家手动改了弹舱状态（与期望不符），标记手动覆盖
            if (override == null && isBayStateDrifted(unit, primary, secondary)) {
                MANUAL_OVERRIDE.put(unit, new int[]{primary, secondary});
            }
            return;
        }

        LAST_INDEX.put(unit, new int[]{primary, secondary});
        MANUAL_OVERRIDE.remove(unit);
        syncBays(unit, primary, secondary);
        restoreRadarLock(unit);
    }

    /**
     * B3：替代被删 WeaponUnitSwitchWeaponMixin 的 seekerOn 复位。
     * 导引头开关绑定当前主武器，切换到没有导引头的主武器后清除旧状态。
     * <p>武器判定须先解开 agent / 多弹种包装（{@link RVP_WeaponResolveHelper#unwrap}）：
     * 否则 agent 包装（如 J15 的 variable_aam）的 {@code withSeeker()} 恒为 false，无弹舱载具
     * 每 tick 走本方法时会把已开启的导引头反复复位关闭。</p>
     */
    private static void syncSeekerOn(WeaponUnit unit) {
        if (!unit.isSeekerOn() || !unit.getVehicle().level().isClientSide()) {
            return;
        }
        AbstractVehicleWeapon<?> primary = RVP_WeaponResolveHelper.currentPrimary(unit);
        if (primary != null && primary.withSeeker()) {
            return;
        }
        Field seekerField = SeekerField.VALUE;
        if (seekerField == null) {
            return;
        }
        try {
            seekerField.setBoolean(unit, false);
        } catch (IllegalAccessException e) {
            // 反射失败：seekerOn 保持原状（极罕见，字段访问已 setAccessible）
        }
    }

    private static void syncBays(WeaponUnit unit, int primary, int secondary) {
        WeaponBayUnit target = resolveTargetBay(unit, primary, secondary);
        for (WeaponBayUnit bay : unit.weaponBayUnits.values()) {
            boolean shouldBeOn = (bay == target);
            if (bay.isOn() != shouldBeOn) {
                // 自动开关弹舱直接写状态字段，绕过本体 WeaponBayUnit.setOn 的
                // "弹舱：开启/关闭"驾驶员提示（仅手动 toggle 弹舱时显示文案）；
                // 同时保留无电源不开关弹舱的语义（等价于本体 setOn 的 hasPower 检查）。
                if (!bay.getVehicle().hasPower()) {
                    continue;
                }
                ((SwitchableUnitAccessor) bay).setOnField(shouldBeOn);
            }
        }
    }

    private static boolean isBayStateDrifted(WeaponUnit unit, int primary, int secondary) {
        WeaponBayUnit target = resolveTargetBay(unit, primary, secondary);
        for (WeaponBayUnit bay : unit.weaponBayUnits.values()) {
            if (bay.isOn() != (bay == target)) {
                return true;
            }
        }
        return false;
    }

    private static WeaponBayUnit resolveTargetBay(WeaponUnit unit, int primary, int secondary) {
        WeaponBayUnit target = null;
        if (primary >= 0 && primary < unit.weapons.size()) {
            target = unit.weaponBayUnits.get(unit.weapons.get(primary));
        }
        if (target == null && secondary >= 0 && secondary < unit.secondaryWeapons.size()) {
            target = unit.weaponBayUnits.get(unit.secondaryWeapons.get(secondary));
        }
        return target;
    }

    private static void restoreRadarLock(WeaponUnit unit) {
        WeaponUnit root = unit.getRootParentWeaponUnit();
        if (root == null) {
            return;
        }
        if (root.getFireControlSensorType() != WeaponUnitData.FireControlSensorType.RF) {
            return;
        }
        RadarUnit radar = RVP_RadarRoleHelper.getLockedRadar(root);
        if (radar == null) {
            return;
        }
        Entity radarLocked = radar.getLockedEntity();
        if (radarLocked != null && radarLocked.isAlive()) {
            root.setLockedEntity(radarLocked);
        }
    }
}
