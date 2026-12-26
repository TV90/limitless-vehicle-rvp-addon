package org.ywzj.rvp.countermeasure;

import com.google.gson.annotations.SerializedName;
import net.minecraft.world.phys.Vec3;

/**
 * 烟雾云属性（RVP_CountermeasureSmokeData），载具 JSON {@code countermeasure.smoke.smoke} 子对象。
 *
 * 视觉和导弹干扰共用展开进度，半径独立配置。
 */
public final class RVP_CountermeasureSmokeData {

    /** 烟雾弹总寿命，单位 Tick，默认 100，读取时最小为 1；包含爆炸前弹道阶段，到期销毁烟幕。 */
    @SerializedName("lifetime_tick")
    private int lifetimeTick = 100;

    /** 烟幕最终半径，单位格，默认 10；用于起爆后的粒子、渲染与普通光学遮挡，读取时最小为 1，非有限值回退默认值。 */
    @SerializedName("radius")
    private float radius = 10.0F;

    /** 导弹查询按最大干扰半径粗筛，保证云心在视线外时也能找到烟幕，单位格。 */
    public static final float MAX_INTERFERENCE_RADIUS = 32.0F;

    /** 导弹干扰半径，单位格，起爆后生效；缺省、非正或非有限值跟随视觉半径，显式值上限 32 格。 */
    @SerializedName("interference_radius")
    private float interferenceRadius;

    /** 起爆后完全展开所需 tick，正值生效；缺省或非正时取剩余寿命的一半，至少 1、最多 40 tick。 */
    @SerializedName("grow_tick")
    private int growTick;

    /** 单轮水平扇形总角度，单位度，默认 0，限制在 0～180；单发始终沿中心线。 */
    @SerializedName("fan_angle")
    private float fanAngle;

    /** 相对水平面的发射仰角，单位度，默认约 19.29，限制在 -90～90；只影响出膛方向。 */
    @SerializedName("launch_pitch")
    private float launchPitch = (float) Math.toDegrees(Math.atan(0.35));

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

    public float getInterferenceRadius() {
        // 未单独配置时沿用当前烟幕的视觉半径。
        return Float.isFinite(interferenceRadius) && interferenceRadius > 0
                ? Math.min(MAX_INTERFERENCE_RADIUS, interferenceRadius) : getRadius();
    }

    public int getGrowTick() {
        // 缺省展开时间按有效寿命计算。
        return growTick > 0 ? growTick : Math.max(1, Math.min(40, (getLifetimeTick() - getExplodeTick()) / 2));
    }

    /** 把本轮各发从左到右均匀投射；水平单位向量由炮塔朝向给出。 */
    public Vec3 launchDirection(Vec3 forward, int index, int count) {
        double yaw = count <= 1 ? 0 : Math.toRadians(Math.max(0, Math.min(180, fanAngle)))
                * (index / (count - 1.0) - 0.5);
        double pitch = Math.toRadians(Math.max(-90, Math.min(90, launchPitch)));
        return forward.yRot((float) -yaw).scale(Math.cos(pitch)).add(0, Math.sin(pitch), 0);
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
