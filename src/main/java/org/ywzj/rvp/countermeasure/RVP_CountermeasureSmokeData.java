package org.ywzj.rvp.countermeasure;

import com.google.gson.annotations.SerializedName;

/**
 * 烟雾云属性（RVP_CountermeasureSmokeData），载具 JSON {@code countermeasure.smoke.smoke} 子对象。
 *
 * <p>烟雾为地面载具干扰物：生成一团随时间膨胀的云（AABB 即禁视区），实现
 * {@link org.ywzj.vehicle.api.entity.SightObstruction} 遮蔽光学制导；目标中心落入
 * 任一存活烟雾云 AABB 时 IR/AIR 脱锁进惯导。</p>
 */
public final class RVP_CountermeasureSmokeData {

    /** 烟雾弹总寿命，单位 Tick，默认 100，读取时最小为 1；包含爆炸前弹道阶段，到期销毁烟幕。 */
    @SerializedName("lifetime_tick")
    private int lifetimeTick = 100;

    /** 烟幕最终半径，单位格，默认 10；仅烟幕爆炸后随时间扩张的遮蔽 AABB 生效，读取时最小为 1，非有限值回退默认值。 */
    @SerializedName("radius")
    private float radius = 10.0F;

    /** 烟雾弹出膛速度，单位格/Tick，默认 1；沿烟幕发射方向发射时生效，负值按 0，非有限值回退默认值。 */
    @SerializedName("speed")
    private float speed = 1.0F;

    /** 烟雾弹飞行阶段的向下速度增量，单位格/Tick²，默认 0.05；爆炸前弹道生效，负值按 0，非有限值回退默认值。 */
    @SerializedName("gravity")
    private float gravity = 0.05F;

    /** 出膛后生成烟幕的延迟，单位 Tick，默认 10，读取时最小为 0；达到延迟后结束弹道阶段并开始扩张。 */
    @SerializedName("explode_tick")
    private int explodeTick = 10;

    /** 烟幕上升速度配置，单位格/Tick，默认 0.03，负值按 0，非有限值回退默认值；当前 getter 未见生产调用，生效范围待核对。 */
    @SerializedName("rise_speed")
    private float riseSpeed = 0.03F;

    /** 遮蔽强度预留值，无单位，默认 1，读取时限制在 0～1；当前生产烟幕不读取本值，不改变遮蔽判定。 */
    @SerializedName("opacity")
    private float opacity = 1.0F;

    /** 烟幕漂移预留值，单位格/Tick，默认 0，非有限值回退 0；当前生产烟幕不读取本值，不改变漂移。 */
    @SerializedName("drift")
    private float drift = 0.0F;

    public int getLifetimeTick() {
        return Math.max(1, lifetimeTick);
    }

    public float getRadius() {
        return Float.isFinite(radius) ? Math.max(1.0F, radius) : 10.0F;
    }

    public float getSpeed() {
        return Float.isFinite(speed) ? Math.max(0.0F, speed) : 1.0F;
    }

    public float getGravity() {
        return Float.isFinite(gravity) ? Math.max(0.0F, gravity) : 0.05F;
    }

    public int getExplodeTick() {
        return Math.max(0, explodeTick);
    }

    public float getRiseSpeed() {
        return Float.isFinite(riseSpeed) ? Math.max(0.0F, riseSpeed) : 0.03F;
    }

    public float getOpacity() {
        return Float.isFinite(opacity) ? Math.max(0.0F, Math.min(1.0F, opacity)) : 1.0F;
    }

    public float getDrift() {
        return Float.isFinite(drift) ? drift : 0.0F;
    }
}
