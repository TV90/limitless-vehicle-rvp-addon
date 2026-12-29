package org.ywzj.rvp.config;

import com.google.gson.annotations.SerializedName;

/** 单发炮快速弹架。槽位配置整体覆盖武器配置；所有计时使用服务端游戏刻。 */
public final class RVP_ReadyRackConfig {
    /** 快速弹架容量（发），不含弹膛，默认 0 禁用，上限 255。 */
    @SerializedName("capacity") private int capacity;
    /** 弹架送膛用时，默认 52 tick。 */
    @SerializedName("chamber_ticks") private int chamberTicks = 52;
    /** 整发从库存直接送膛或补入弹架用时，默认 150 tick。 */
    @SerializedName("transfer_ticks") private int transferTicks = 150;
    /** 停火到允许补架的间隔，默认 60 tick，不延迟空膛装填。 */
    @SerializedName("idle_ticks") private int idleTicks = 60;

    public int capacity() { return Math.max(0, Math.min(255, capacity)); }
    public int chamberTicks() { return Math.max(1, chamberTicks); }
    public int transferTicks() { return Math.max(1, transferTicks); }
    public int idleTicks() { return Math.max(0, idleTicks); }
}
