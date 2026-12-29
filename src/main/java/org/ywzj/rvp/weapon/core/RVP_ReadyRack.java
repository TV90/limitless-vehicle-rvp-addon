package org.ywzj.rvp.weapon.core;

import net.minecraft.nbt.CompoundTag;
import org.ywzj.rvp.config.RVP_ReadyRackConfig;

/** 单个物理弹架。弹膛归本体武器所有，搬运完成前弹药仍在来源处。 */
public final class RVP_ReadyRack {
    /** 供测试和装填入口共用。-1 代表创造弹药。 */
    public static final int UNLIMITED = -1;
    /** 弹架现有发数。 */
    private int rounds;
    /** 已停火刻数。 */
    private int idle;
    /** 当前搬运动作已完成的刻数。 */
    private int elapsed;
    /** 本次是否在为弹膛装填，区分后台搬运与阻塞射击的装填。 */
    private boolean chamber;
    /** 防止发射所在刻或重复遍历武器时提前推进一次。 */
    private long lastTick = Long.MIN_VALUE;

    public RVP_ReadyRack(int initial) { rounds = Math.max(0, initial); }
    public int rounds() { return rounds; }
    public int elapsed() { return elapsed; }

    /** 只在实际扣除弹膛弹药后重置；中断补架不扣库存。 */
    public void fired(long now) {
        idle = elapsed = 0;
        chamber = true;
        lastTick = now;
    }

    /** 库存扣除回调。仅在搬运到达时执行，防止中途移出物品仍能获得弹药。 */
    public boolean step(RVP_ReadyRackConfig spec, long now, boolean loaded, boolean available,
                        java.util.function.BooleanSupplier take) {
        if (lastTick == now) return false;
        lastTick = now;
        rounds = Math.min(spec.capacity(), rounds);
        boolean waiting = idle < spec.idleTicks();
        if (waiting) idle++;
        if (chamber == loaded) {
            chamber = !loaded;
            elapsed = 0;
        }
        if (!loaded && rounds > 0) {
            if (++elapsed < spec.chamberTicks()) return false;
            rounds--;
            elapsed = 0;
            chamber = false;
            return true;
        }
        // 空膛空架直接从库存装膛。膛内有弹时，先完整等待停火间隔再开始补架。
        if (!available || (loaded && (rounds >= spec.capacity() || waiting))) {
            elapsed = 0;
            return false;
        }
        if (++elapsed < spec.transferTicks()) return false;
        elapsed = 0;
        if (!take.getAsBoolean()) return false;
        if (loaded) rounds++;
        chamber = false;
        return !loaded;
    }

    /** 空膛才阻塞开火；后台补架独立显示进度。 */
    public int remaining(RVP_ReadyRackConfig spec, boolean loaded, boolean available) {
        if (loaded || (rounds == 0 && !available)) return 0;
        return Math.max(1, (rounds > 0 ? spec.chamberTicks() : spec.transferTicks()) - elapsed);
    }

    /** 单整数同步弹架发数、进度千分比及动作类型。-1 保留给普通武器。 */
    public int display(RVP_ReadyRackConfig spec, boolean loaded) {
        int total = !loaded && rounds > 0 ? spec.chamberTicks() : spec.transferTicks();
        return rounds | (Math.min(1000, (int)(1000L * elapsed / total)) << 8)
                | (loaded ? 1 << 18 : 0);
    }

    /** 大小两处 HUD 共用同一份快照，进度位不参与计数。 */
    public static String readout(int chamber, int display, int stock) {
        return Math.max(0, chamber) + "/" + (display & 255) + "/"
                + (stock == UNLIMITED ? "∞" : Integer.toString(stock));
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Rounds", rounds);
        tag.putInt("Idle", idle);
        tag.putInt("Elapsed", elapsed);
        tag.putBoolean("Chamber", chamber);
        return tag;
    }

    public static RVP_ReadyRack load(CompoundTag tag) {
        var state = new RVP_ReadyRack(tag.getInt("Rounds"));
        state.idle = Math.max(0, tag.getInt("Idle"));
        state.elapsed = Math.max(0, tag.getInt("Elapsed"));
        state.chamber = tag.getBoolean("Chamber");
        return state;
    }
}
