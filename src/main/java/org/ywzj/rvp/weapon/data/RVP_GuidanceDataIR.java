package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import org.jetbrains.annotations.Nullable;

/**
 * IR 制导专属扩展数据（{@code guidance_data} 的按制导类型子类，仅 {@code guidance_type:"IR"} 可用；
 * 其它制导类型写本类字段会被 {@link RVP_GuidanceDataAdapter} 拒绝并抛 JsonParseException）。
 *
 * <p>承载「IR 导引头连续跟踪锁定」三参数：IR 锁定（armed）= 同一目标连续
 * {@link #seekerLockDwellTick} tick 待在该导引头自己的跟踪包线内；追踪期短暂掉出包线由
 * {@link #seekerDwellGraceTick} 宽限（不涨不降）；锁定后超包线保活由 {@link #seekerHoldGraceTick}
 * 承接（吸收原 IR_RELOCK_GRACE_TICKS=6 与 HMD 的 20）。三字段均可缺省，缺省即 20/3/6。</p>
 */
public class RVP_GuidanceDataIR extends RVP_GuidanceData {

    /** IR 同一目标连续留在跟踪包线内到落锁的时间，单位 Tick，默认 null，实际回退 20；负值按 0，0 捕获即锁，玩家与 AI 共用。 */
    @SerializedName("seeker_lock_dwell_tick")
    private Integer seekerLockDwellTick;

    /** IR 落锁前短暂掉出跟踪包线的宽限时间，单位 Tick，默认 null，实际回退 3；负值按 0，宽限内驻留进度不增不减，超时清零重扫。 */
    @SerializedName("seeker_dwell_grace_tick")
    private Integer seekerDwellGraceTick;

    /** IR 已锁定目标掉出保持包线后的保活时间，单位 Tick，默认 null，实际回退 6；负值按 0，超过宽限后脱锁，仅 IR 锁定保持使用。 */
    @SerializedName("seeker_lock_hold_grace_tick")
    private Integer seekerHoldGraceTick;

    /**
     * 发射前导引头参考的同车武器站 part ID。缺省、空值或找不到武器站时沿用发射站。
     * 配置后，搜索、保锁和离轴判定跟随该站当前朝向，发射位置与出筒方向仍由发射站决定。
     */
    @SerializedName("launch_seeker_direction_part")
    private String launchSeekerDirectionPart;

    @Nullable
    public String getLaunchSeekerDirectionPart() {
        if (launchSeekerDirectionPart == null || launchSeekerDirectionPart.isBlank()) {
            return null;
        }
        return launchSeekerDirectionPart.trim();
    }

    /**
     * 落锁驻留双端解析：非 IR 数据实例或未配置回退默认 20。
     */
    public static int resolveLockDwellTick(@Nullable RVP_GuidanceData data) {
        return data instanceof RVP_GuidanceDataIR ir && ir.seekerLockDwellTick != null
                ? Math.max(0, ir.seekerLockDwellTick) : 20;
    }

    /** 追踪宽限双端解析：非 IR 数据实例或未配置回退默认 3。 */
    public static int resolveDwellGraceTick(@Nullable RVP_GuidanceData data) {
        return data instanceof RVP_GuidanceDataIR ir && ir.seekerDwellGraceTick != null
                ? Math.max(0, ir.seekerDwellGraceTick) : 3;
    }

    /** 锁定保活双端解析：非 IR 数据实例或未配置回退默认 6。 */
    public static int resolveHoldGraceTick(@Nullable RVP_GuidanceData data) {
        return data instanceof RVP_GuidanceDataIR ir && ir.seekerHoldGraceTick != null
                ? Math.max(0, ir.seekerHoldGraceTick) : 6;
    }
}
