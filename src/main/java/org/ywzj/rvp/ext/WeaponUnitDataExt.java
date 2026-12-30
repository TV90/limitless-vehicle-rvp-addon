package org.ywzj.rvp.ext;

import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.config.RVP_RearDepressionBlockConfig;
import org.ywzj.rvp.config.RVP_SightFireDisguiseConfig;
import org.ywzj.rvp.config.RVP_ThermalImagerType;

import java.util.List;

public interface WeaponUnitDataExt {
    /** 取得RVP武器站火控模式。 */
    String ywzj_rvp$getFireControlMode();

    default boolean ywzj_rvp$usesLaserRangefinder() {
        return false;
    }

    default boolean ywzj_rvp$operatorViewFollowPitch() {
        return false;
    }

    default boolean ywzj_rvp$usesCoincidenceRangefinder() {
        return false;
    }

    /** 读取武器站的 CRT 准星样式，未配置时使用默认线框。 */
    default String ywzj_rvp$getScopeReticle() {
        return null;
    }

    /** 取得预瞄圈火控三态开放子集（原始 JSON 字符串数组）；null（JSON 未配置）表示三种全有。 */
    List<String> ywzj_rvp$getFireControlModes();

    /** 取得现有RF软火控离轴角，单位为度。 */
    float ywzj_rvp$getRfOffAxisDeg();

    /** 取得通用弹道提前量火控离轴角，单位为度。 */
    float ywzj_rvp$getFireControlOffAxisDeg();

    /** 查询是否关闭CRT后处理效果。 */
    boolean ywzj_rvp$disableCrtEffect();

    /** 查询开镜相机挂点是否跟随炮管俯仰（crt_ui_operator 语法糖展开的目标开关）；默认 false。 */
    boolean ywzj_rvp$opticalSightFollowPitch();

    /** 子站绕自己的耳轴跟随母站俯仰，默认关闭。 */
    boolean ywzj_rvp$followParentPitch();

    /** 取得仅跟随父部件姿态的部件ID列表。 */
    List<String> ywzj_rvp$getFollowParentOnlyPartUnitIds();

    /** 取得用于补充炮闩的结构骨骼名称列表。 */
    List<String> ywzj_rvp$getStructureBoltBones();
    /** 观瞄基准枢轴（渲染模型骨块 pivot，像素单位）；为 null 时退回武器站自身枢轴。 */
    Vec3 ywzj_rvp$getOpticalSightPivot();
    /** 查询开镜视点是否绕已配置的观瞄枢轴随武器站偏航旋转；默认 false。 */
    default boolean ywzj_rvp$opticalSightPivotFollowsYaw() { return false; }
    /** 观瞄视角射弹原点分离配置；为 null（JSON 未配置）时功能关闭。 */
    RVP_SightFireDisguiseConfig ywzj_rvp$getSightFireDisguise();

    /** 车尾分段无俯角配置；null（JSON 未配置）时功能关闭。 */
    RVP_RearDepressionBlockConfig ywzj_rvp$getRearDepressionBlock();

    /** 夜视仪选配（weapon unit 级，与本体 withThermalImager 同级）；默认 false。 */
    boolean ywzj_rvp$withNightVision();

    /** 取得本站热像配置（清晰度与可用颜色，首项为默认色）。 */
    RVP_ThermalImagerType ywzj_rvp$getThermalImagerType();

    /** 焦点锁定吸附载具半径，单位为格；0=关闭。 */
    float ywzj_rvp$getFocusLockSnapRadius();
}
