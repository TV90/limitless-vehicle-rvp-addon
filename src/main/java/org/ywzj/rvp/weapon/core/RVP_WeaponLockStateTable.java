package org.ywzj.rvp.weapon.core;

import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * B3 旁路状态表：替代被删的 {@code WeaponUnitArmMixin} /
 * {@code WeaponUnitExternalRadarLockMixin} / {@code WeaponUnitPendingRadarLockMixin}
 * 三个接口注入（mixin 移除后 {@code instanceof XxxExt} 恒为 false，链路已断）。
 *
 * <p>原 3 个 Ext 接口的状态字段全部迁移到本表（以 {@link WeaponUnit} 实例为 key，
 * 客户端/服务端各自进程独立，与原字段语义一致）。RVP 各调用方从
 * {@code instanceof XxxExt} + 接口调用改为直接调用本表静态方法。</p>
 */
public final class RVP_WeaponLockStateTable {

    private RVP_WeaponLockStateTable() {}

    /**
     * 三张按武器站记录的锁定/预选表全部弱键化：值都是纯数值/记录，不反向引用 WeaponUnit，
     * 载具卸载后允许旧站与旧维度被回收；停服/卸载时另有 {@link #clearAll()} 立即清空。
     */
    private static final Map<WeaponUnit, ArmState> ARM_STATES =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<WeaponUnit, ExternalLockState> EXTERNAL_STATES =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<WeaponUnit, Integer> PENDING_IDS =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * 待定雷达锁宽限（2026-10-08）：pending 实体在客户端原生跟踪范围外（BVR 广播克隆）解析不到时，
     * 在宽限期内保留 pending 并维持炮塔指向最后已知位置，等战术地图 assist 重发或目标进入
     * 跟踪雷达探测表后落锁；随 {@link #clearPendingRadarLockEntityId} 同生命周期清理。
     */
    public record PendingLockGrace(long expireTick, Vec3 lastPos) {
    }

    private static final Map<WeaponUnit, PendingLockGrace> PENDING_LOCK_GRACE =
            Collections.synchronizedMap(new WeakHashMap<>());

    /** 标记待定雷达锁宽限（applyRequestedLock 每次 pending 重发时刷新）。 */
    public static void markPendingRadarLockGrace(WeaponUnit unit, long expireTick, Vec3 lastPos) {
        if (unit != null) {
            PENDING_LOCK_GRACE.put(unit, new PendingLockGrace(expireTick, lastPos));
        }
    }

    /** @return 待定雷达锁宽限；无则 null。 */
    public static PendingLockGrace getPendingRadarLockGrace(WeaponUnit unit) {
        return unit == null ? null : PENDING_LOCK_GRACE.get(unit);
    }

    /** 清除待定雷达锁宽限。 */
    public static void clearPendingRadarLockGrace(WeaponUnit unit) {
        if (unit != null) {
            PENDING_LOCK_GRACE.remove(unit);
        }
    }

    /** 世界卸载/停服时清空全部锁定侧表；弱键只是兜底，不能保证立刻回收。 */
    public static void clearAll() {
        ARM_STATES.clear();
        EXTERNAL_STATES.clear();
        PENDING_IDS.clear();
        PENDING_LOCK_GRACE.clear();
    }

    // ===================== ARM 预选目标 =====================

    public static int getArmPreselectedVehicleId(WeaponUnit unit) {
        ArmState state = ARM_STATES.get(unit);
        return state != null ? state.vehicleId : -1;
    }

    public static int getArmPreselectedRadarIndex(WeaponUnit unit) {
        ArmState state = ARM_STATES.get(unit);
        return state != null ? state.radarIndex : -1;
    }

    @Nullable
    public static Vec3 getArmPreselectedPos(WeaponUnit unit) {
        ArmState state = ARM_STATES.get(unit);
        return state != null ? state.pos : null;
    }

    /** 客户端与 AI 自行扫描得到的预选，不作为服务端玩家的发射授权。 */
    public static void setArmPreselected(WeaponUnit unit, int vehicleId, int radarIndex, @Nullable Vec3 pos) {
        if (vehicleId < 0) {
            clearArmPreselected(unit);
            return;
        }
        ARM_STATES.put(unit, new ArmState(vehicleId, radarIndex, pos, null, null));
    }

    /** 玩家只请求选择某个辐射源。遮挡可随时变化，服务端不保存客户端坐标或可发射标志。 */
    public static void requestArmEmitter(WeaponUnit unit, UUID operator, UUID target, int vehicleId, int radarIndex) {
        ARM_STATES.put(unit, new ArmState(vehicleId, radarIndex, null, operator, target));
    }

    /** 换座、换人或实体 ID 被复用时，旧请求不能授权新操作者或新目标。 */
    public static boolean matchesArmRequest(WeaponUnit unit, UUID operator, UUID target) {
        ArmState state = ARM_STATES.get(unit);
        return state != null && operator.equals(state.operator) && target.equals(state.target);
    }

    public static void clearArmPreselected(WeaponUnit unit) {
        ARM_STATES.remove(unit);
    }

    // ===================== 外部雷达锁定 =====================

    public static int getExternalRadarRequestedEntityId(WeaponUnit unit) {
        ExternalLockState state = EXTERNAL_STATES.get(unit);
        return state != null ? state.requestedEntityId : Integer.MIN_VALUE;
    }

    public static void setExternalRadarRequestedEntityId(WeaponUnit unit, int entityId) {
        EXTERNAL_STATES.computeIfAbsent(unit, u -> new ExternalLockState()).requestedEntityId = entityId;
    }

    public static void clearExternalRadarRequestedEntityId(WeaponUnit unit) {
        ExternalLockState state = EXTERNAL_STATES.get(unit);
        if (state != null) {
            state.requestedEntityId = Integer.MIN_VALUE;
        }
    }

    public static int getExternalRadarLockedEntityId(WeaponUnit unit) {
        ExternalLockState state = EXTERNAL_STATES.get(unit);
        return state != null ? state.lockedEntityId : Integer.MIN_VALUE;
    }

    public static void setExternalRadarLockedEntityId(WeaponUnit unit, int entityId) {
        EXTERNAL_STATES.computeIfAbsent(unit, u -> new ExternalLockState()).lockedEntityId = entityId;
    }

    public static void clearExternalRadarLockedEntityId(WeaponUnit unit) {
        ExternalLockState state = EXTERNAL_STATES.get(unit);
        if (state != null) {
            state.lockedEntityId = Integer.MIN_VALUE;
        }
    }

    // ===================== 待定雷达锁定 =====================

    public static int getPendingRadarLockEntityId(WeaponUnit unit) {
        Integer pendingId = PENDING_IDS.get(unit);
        return pendingId != null ? pendingId : Integer.MIN_VALUE;
    }

    public static void setPendingRadarLockEntityId(WeaponUnit unit, int entityId) {
        PENDING_IDS.put(unit, entityId);
    }

    public static void clearPendingRadarLockEntityId(WeaponUnit unit) {
        PENDING_LOCK_GRACE.remove(unit);
        PENDING_IDS.remove(unit);
    }

    private record ArmState(
            /** 预选载具的世界实体编号。 */ int vehicleId,
            /** 真实雷达部件索引，或伪辐射源索引。 */ int radarIndex,
            /** 客户端或 AI 观察到的位置。 */ @Nullable Vec3 pos,
            /** 服务端收到请求时的乘员。 */ @Nullable UUID operator,
            /** 服务端收到请求时的目标身份。 */ @Nullable UUID target) {}

    private static final class ExternalLockState {
        int requestedEntityId = Integer.MIN_VALUE;
        int lockedEntityId = Integer.MIN_VALUE;
    }
}
