package org.ywzj.rvp.weapon.core;

import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_FireData;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 机枪动态散布：所有 {@code rvp:machinegun} 武器强制启用。
 *
 * <p>散布上限为数据读取到的 {@code spread}（或顶层 {@code inaccuracy}），起始下限为
 * {@code spread_min}（缺省为上限的十分之一）。内部维护归一化比例 {@code bloom ∈ [0,1]}：
 * 0 对应 spread_min，1 对应 spread，实际散布 = spread_min + (spread - spread_min) × bloom。
 * 每次成功出弹按当前 bloom 取样出弹，然后增加 {@code spread_growth}% 差值；停火超过
 * {@code spread_recovery_delay} Tick 后，每 Tick 按 {@code spread_recovery}%/秒 持续降低 bloom，
 * 中途恢复的比例保留给下一发使用，体现短点射保住精度、长扫射散布扩大的手感。</p>
 */
public final class RVP_WeaponSpreadManager {

    /** 每辆车内按武器站 id + 武器序号保存散布状态，键与热量表同源，两端构造顺序一致。 */
    private static final Map<AbstractVehicle, Map<WeaponKey, SpreadState>> WEAPON_SPREAD = new WeakHashMap<>();

    /** 保护散布表与状态读改写的互斥锁（单机客户端/服务端两线程会交替访问同一静态表）。 */
    private static final Object LOCK = new Object();

    public record WeaponKey(String partUnitId, int weaponIndex) {}

    private RVP_WeaponSpreadManager() {}

    /** Toggle Tick：按世界 gameTime 推进停火后的散布恢复；仅 rvp:machinegun 建状态。 */
    public static void tick(RVP_WeaponBase weapon) {
        synchronized (LOCK) {
            SpreadSpec spec = resolveSpec(weapon);
            if (spec == null) {
                return;
            }
            tickState(spec, tickClock(weapon));
        }
    }

    /**
     * 记录一次成功出弹：先推进到当前刻的恢复量，再增加 {@code spread_growth}% 并刷新最近射击刻。
     * 必须在本发弹体生成之后调用，首发才能按当前（含已恢复）的比例出弹。
     */
    public static void onShotFired(RVP_WeaponBase weapon) {
        synchronized (LOCK) {
            SpreadSpec spec = resolveSpec(weapon);
            if (spec == null) {
                return;
            }
            long now = tickClock(weapon);
            tickState(spec, now);
            SpreadState state = spec.state();
            state.lastShotTick = now;
            state.bloom = Math.min(1f, state.bloom + spec.growthPercent() / 100f);
        }
    }

    /**
     * 本次出弹实际使用的散布（度）：spread_min + (spread - spread_min) × 当前 bloom。
     * 非 rvp:machinegun 或散布上限不大于 0 时直接返回原散布，不分配状态条目。
     */
    public static float effectiveSpread(RVP_WeaponBase weapon) {
        synchronized (LOCK) {
            RVP_WeaponData data = weapon.getData();
            float maxSpread = data.getInaccuracy();
            if (maxSpread <= 0f || data.getWeaponKind() != RVP_EnumWeaponKind.MACHINEGUN) {
                return maxSpread;
            }
            SpreadSpec spec = resolveSpec(weapon);
            if (spec == null) {
                return maxSpread;
            }
            tickState(spec, tickClock(weapon));
            float span = spec.maxSpread() - spec.minSpread();
            return spec.minSpread() + span * spec.state().bloom;
        }
    }

    private static SpreadSpec resolveSpec(RVP_WeaponBase weapon) {
        RVP_WeaponData data = weapon.getData();
        if (data.getWeaponKind() != RVP_EnumWeaponKind.MACHINEGUN) {
            return null;
        }
        float maxSpread = data.getInaccuracy();
        if (maxSpread <= 0f) {
            return null;
        }
        RVP_FireData fire = data.getFireData();
        float minSpread = fire.resolveSpreadMin(maxSpread);
        SpreadState state = WEAPON_SPREAD
                .computeIfAbsent(weapon.getVehicle(), ignored -> new HashMap<>())
                .computeIfAbsent(weaponKey(weapon), ignored -> new SpreadState());
        return new SpreadSpec(state, minSpread, maxSpread, fire.getSpreadGrowth(),
                fire.getSpreadRecovery(), fire.getSpreadRecoveryDelay());
    }

    /** 双端一致的时间域：取世界 gameTime（服务端同步到客户端），±1 Tick 抖动对散布手感无影响。 */
    private static long tickClock(RVP_WeaponBase weapon) {
        return weapon.getVehicle().level().getGameTime();
    }

    /** 由武器站 id + 武器序号组成跨端一致的键，站 id 缺失时退化为空串（仍按序号区分）。 */
    private static WeaponKey weaponKey(RVP_WeaponBase weapon) {
        WeaponUnit unit = weapon.getWeaponUnit();
        String partId = unit == null || unit.getId() == null ? "" : unit.getId();
        return new WeaponKey(partId, weapon.getIndex());
    }

    private static void tickState(SpreadSpec spec, long tickCount) {
        SpreadState state = spec.state();
        if (state.lastTick == Long.MIN_VALUE) {
            state.lastTick = tickCount;
            return;
        }
        // 单机两端交替访问同一静态表，落后的一端不能回拨已结算刻，否则同刻会重复扣恢复量。
        if (tickCount <= state.lastTick) {
            return;
        }
        long elapsedStart = state.lastTick;
        state.lastTick = tickCount;
        if (state.bloom <= 0f || spec.recoveryPercent() <= 0f) {
            return;
        }
        // 停火延迟内不恢复；跨过延迟起点的本次结算只计算延迟之后的 Tick 数。
        long recoverStart = state.lastShotTick == Long.MIN_VALUE
                ? elapsedStart
                : state.lastShotTick + spec.recoveryDelayTicks();
        long recoverTicks = tickCount - Math.max(elapsedStart, recoverStart);
        if (recoverTicks <= 0) {
            return;
        }
        double seconds = recoverTicks / 20.0;
        float decay = (float) ((spec.recoveryPercent() / 100.0) * seconds);
        state.bloom = Math.max(0f, state.bloom - decay);
    }

    private static final class SpreadState {
        /** 当前散布比例 0～1：0 = spread_min，1 = spread 上限。 */
        private float bloom;
        /** 上次推进恢复的世界 gameTime。 */
        private long lastTick = Long.MIN_VALUE;
        /** 最近一次成功出弹的世界 gameTime；未射击时为 Long.MIN_VALUE。 */
        private long lastShotTick = Long.MIN_VALUE;
    }

    private record SpreadSpec(
            SpreadState state,
            float minSpread,
            float maxSpread,
            float growthPercent,
            float recoveryPercent,
            int recoveryDelayTicks
    ) {}
}
