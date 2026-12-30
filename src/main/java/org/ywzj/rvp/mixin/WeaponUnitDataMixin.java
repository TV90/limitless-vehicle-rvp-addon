package org.ywzj.rvp.mixin;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.model.BedrockBone;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.model.BedrockCube;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.model.BedrockModel;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.debug.RVP_HitboxDebug;
import org.ywzj.rvp.config.RVP_RearDepressionBlockConfig;
import org.ywzj.rvp.config.RVP_SightFireDisguiseConfig;
import org.ywzj.rvp.config.RVP_ThermalImagerType;
import org.ywzj.rvp.ext.WeaponUnitDataExt;
import org.ywzj.rvp.ext.WeaponUnitPojoExt;
import org.ywzj.rvp.mixin.accessor.PartUnitDataAccessor;
import org.ywzj.vehicle.custom.part.data.PartUnitData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitPojo;
import org.ywzj.vehicle.vehicle.pojo.Bolt;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Mixin(value = WeaponUnitData.class, remap = false)
public class WeaponUnitDataMixin implements WeaponUnitDataExt {
    /** 本体炮闩列表；用于把RVP额外结构骨骼转换成发射点。 */
    @Shadow private List<Bolt> bolts;

    /** 本体俯仰旋转组；用于计算额外炮闩相对主旋转组的偏移。 */
    @Shadow private VehicleCubeGroup xTurnGroup;

    /** 武器站RVP火控模式；默认空字符串表示完全使用本体火控。 */
    @Unique
    private String ywzj_rvp$fireControlMode = "";

    @Unique
    private boolean ywzj_rvp$laserRangefinder;

    @Unique
    private boolean ywzj_rvp$coincidenceRangefinder;

    @Unique
    private boolean ywzj_rvp$operatorViewFollowPitch;

    /** 供客户端 CRT 绘制使用的线框样式。 */
    @Unique
    private String ywzj_rvp$scopeReticle;

    /** 预瞄圈火控三态开放子集；null（JSON 未配置）= 三种全有，掩码归一由消费端负责。 */
    @Unique
    private List<String> ywzj_rvp$fireControlModes;

    /** 现有 {@code rvp_rf} 模式离轴角，单位为度，默认10度，仅在RF软火控生效。 */
    @Unique
    private float ywzj_rvp$rfOffAxisDeg = 10.0f;

    /** 通用弹道提前量模式离轴角，单位为度，默认10度，仅在 {@code rvp_ballistic_lead} 生效。 */
    @Unique
    private float ywzj_rvp$fireControlOffAxisDeg = 10.0f;

    /** 是否关闭该武器站的CRT后处理效果；默认false。 */
    @Unique
    private boolean ywzj_rvp$disableCrtEffect;

    /** 开镜相机挂点跟随炮管俯仰（crt_ui_operator 语法糖展开的目标开关）；默认false（未配置=保持本体行为）。 */
    @Unique
    private boolean ywzj_rvp$opticalSightFollowPitch;

    /** 布尔开关，默认 false。仅同座副武器有独立耳轴且挂在方位骨下时启用。 */
    @Unique
    private boolean ywzj_rvp$followParentPitch;

    /** 仅跟随父部件姿态的部件ID列表；默认空列表。 */
    @Unique
    private List<String> ywzj_rvp$followParentOnlyPartUnitIds = List.of();

    /** 用于补充炮闩的结构骨骼名称列表；默认空列表。 */
    @Unique
    private List<String> ywzj_rvp$structureBoltBones = List.of();

    /** 观瞄基准枢轴，单位为模型像素；未配置时为null并回退武器站自身枢轴。 */
    @Unique
    private Vec3 ywzj_rvp$opticalSightPivot;

    /** 开镜视点绕渲染模型观瞄枢轴随武器站偏航；默认 false，有观瞄枢轴和视点偏移时生效。 */
    @Unique
    private boolean ywzj_rvp$opticalSightPivotFollowsYaw;

    /** 观瞄视角射弹原点分离配置；未配置时为null并关闭该功能。 */
    @Unique
    private RVP_SightFireDisguiseConfig ywzj_rvp$sightFireDisguise;

    /** 车尾分段无俯角配置；未配置时为null并关闭该功能。 */
    @Unique
    private RVP_RearDepressionBlockConfig ywzj_rvp$rearDepressionBlock;

    /** 夜视仪选配（从 pojo 透传，与本体 withThermalImager 同级）；默认 false。 */
    @Unique
    private boolean ywzj_rvp$withNightVision;

    /** 本站热像配置，默认 [high, white_hot]。 */
    @Unique
    private RVP_ThermalImagerType ywzj_rvp$thermalImagerType = RVP_ThermalImagerType.DEFAULT;

    /** 焦点锁定吸附载具半径，单位为格；0=关闭。 */
    @Unique
    private float ywzj_rvp$focusLockSnapRadius;

    @Inject(method = "<init>(Lorg/ywzj/vehicle/custom/part/data/WeaponUnitPojo;)V", at = @At("TAIL"), remap = false)
    private void ywzj_rvp$init(WeaponUnitPojo pojo, CallbackInfo ci) {
        if (pojo instanceof WeaponUnitPojoExt ext) {
            this.ywzj_rvp$fireControlMode = ext.ywzj_rvp$getFireControlMode();
            this.ywzj_rvp$laserRangefinder = ext.ywzj_rvp$usesLaserRangefinder();
            this.ywzj_rvp$coincidenceRangefinder = ext.ywzj_rvp$usesCoincidenceRangefinder();
            this.ywzj_rvp$operatorViewFollowPitch = ext.ywzj_rvp$operatorViewFollowPitch();
            this.ywzj_rvp$scopeReticle = ext.ywzj_rvp$getScopeReticle();
            this.ywzj_rvp$fireControlModes = ywzj_rvp$safeCopy(ext.ywzj_rvp$getFireControlModes());
            this.ywzj_rvp$rfOffAxisDeg = ext.ywzj_rvp$getRfOffAxisDeg();
            this.ywzj_rvp$fireControlOffAxisDeg = ext.ywzj_rvp$getFireControlOffAxisDeg();
            this.ywzj_rvp$disableCrtEffect = ext.ywzj_rvp$disableCrtEffect();
            this.ywzj_rvp$opticalSightFollowPitch = ext.ywzj_rvp$opticalSightFollowPitch();
            this.ywzj_rvp$followParentPitch = ext.ywzj_rvp$followParentPitch();
            this.ywzj_rvp$followParentOnlyPartUnitIds = ywzj_rvp$safeCopy(ext.ywzj_rvp$getFollowParentOnlyPartUnitIds());
            this.ywzj_rvp$structureBoltBones = ywzj_rvp$safeCopy(ext.ywzj_rvp$getStructureBoltBones());
            this.ywzj_rvp$opticalSightPivot = ext.ywzj_rvp$getOpticalSightPivot();
            this.ywzj_rvp$opticalSightPivotFollowsYaw = ext.ywzj_rvp$opticalSightPivotFollowsYaw();
            this.ywzj_rvp$sightFireDisguise = ext.ywzj_rvp$getSightFireDisguise();
            this.ywzj_rvp$rearDepressionBlock = ext.ywzj_rvp$getRearDepressionBlock();
            this.ywzj_rvp$withNightVision = ext.ywzj_rvp$withNightVision();
            // 从同一武器站的配置读取热像清晰度与可用颜色，换座时随当前武器站切换。
            this.ywzj_rvp$thermalImagerType = ext.ywzj_rvp$getThermalImagerType();
            this.ywzj_rvp$focusLockSnapRadius = ext.ywzj_rvp$getFocusLockSnapRadius();
            RVP_HitboxDebug.noteConfigLoaded(this.ywzj_rvp$followParentOnlyPartUnitIds);
        }
    }

    @Inject(method = "initStructureModel", at = @At("TAIL"), remap = false)
    private void ywzj_rvp$initExtraBoltBones(BedrockModel model,
                                             Map<BedrockBone, VehicleCubeGroup> vehiclePartGroups,
                                             CallbackInfo ci) {
        if (model == null || ywzj_rvp$structureBoltBones == null || ywzj_rvp$structureBoltBones.isEmpty()) {
            return;
        }
        Vec3 pivot = this.xTurnGroup != null ? this.xTurnGroup.globalTransform().offset() : Vec3.ZERO;
        // structureBone 定义在父类 PartUnitData，Mixin 无法 @Shadow 继承字段/方法，直接 cast 调用公共 getter
        String mainBoneName = ((PartUnitData) (Object) this).getStructureBone() == null ? ""
                : ((PartUnitData) (Object) this).getStructureBone() + "_barrel";
        List<Bolt> extra = new ArrayList<>();
        for (String boneName : ywzj_rvp$structureBoltBones) {
            if (boneName == null || boneName.isBlank() || boneName.equals(mainBoneName)) {
                // 主炮闩骨骼（structureBone + "_barrel"）已由本体 buildBolts 处理，跳过避免重复
                continue;
            }
            BedrockBone bone = model.getBoneMap().get(boneName);
            if (bone == null) {
                continue;
            }
            Vec3 groupDelta = Vec3.ZERO;
            VehicleCubeGroup group = vehiclePartGroups.get(bone);
            if (group != null) {
                // 额外发射骨骼相对主炮闩组原点的模型空间偏移（格单位）
                groupDelta = group.globalTransform().offset().subtract(pivot);
            }
            ywzj_rvp$appendBoltsFromBone(bone, groupDelta, extra);
        }
        if (extra.isEmpty()) {
            return;
        }
        List<Bolt> base = this.bolts == null ? List.of() : this.bolts;
        boolean baseIsDefaultFallback = base.size() == 1
                && Vec3.ZERO.equals(base.get(0).offset)
                && base.get(0).barrelLength == 0.0f;
        if (baseIsDefaultFallback) {
            // 本体只有"未配置炮闩"的兜底 bolt，直接以 rvp_structure_bolt_bones 重建
            this.bolts = extra;
        } else {
            List<Bolt> merged = new ArrayList<>(base);
            merged.addAll(extra);
            this.bolts = merged;
        }
    }

    /**
     * 与本体 {@code buildBolts} 等价：把发射骨骼的每个 Cube 视为一个炮管生成 bolt。
     * {@code childOffset} 为相对主炮闩组原点的初始偏移（格单位），子骨骼平移按像素/16 累加。
     */
    @Unique
    private void ywzj_rvp$appendBoltsFromBone(BedrockBone bone,
                                              Vec3 childOffset,
                                              List<Bolt> out) {
        for (BedrockCube cube : bone.cubes) {
            float x = cube.x() + cube.width() / 2;
            float y = cube.y() + cube.height() / 2;
            float z = cube.z();
            Vec3 boltOffset = new Vec3(bone.rotation.transform(new Vector3f(x, y, z)));
            boltOffset = boltOffset.add(childOffset);
            float barrelLength = cube.depth();
            Vector3f selfRot = new Vector3f();
            bone.rotation.getEulerAnglesYXZ(selfRot);
            out.add(new Bolt(boltOffset, barrelLength,
                    (float) Math.toDegrees(selfRot.x), (float) Math.toDegrees(-selfRot.y)));
        }
        for (BedrockBone child : bone.getChildren()) {
            ywzj_rvp$appendBoltsFromBone(child,
                    childOffset.add(child.x / 16, child.y / 16, child.z / 16), out);
        }
    }

    @Unique
    private static List<String> ywzj_rvp$safeCopy(List<String> values) {
        return values == null ? List.of() : List.copyOf(values);
    }

    @Override
    public boolean ywzj_rvp$usesLaserRangefinder() {
        return ywzj_rvp$laserRangefinder;
    }

    @Override
    public boolean ywzj_rvp$operatorViewFollowPitch() {
        return ywzj_rvp$operatorViewFollowPitch;
    }

    @Override
    public boolean ywzj_rvp$usesCoincidenceRangefinder() {
        return ywzj_rvp$coincidenceRangefinder;
    }

    @Override
    public String ywzj_rvp$getScopeReticle() {
        return ywzj_rvp$scopeReticle;
    }

    @Override
    public String ywzj_rvp$getFireControlMode() {
        return ywzj_rvp$fireControlMode;
    }

    @Override
    public List<String> ywzj_rvp$getFireControlModes() {
        return ywzj_rvp$fireControlModes;
    }

    @Override
    public float ywzj_rvp$getRfOffAxisDeg() {
        return ywzj_rvp$rfOffAxisDeg;
    }

    @Override
    public float ywzj_rvp$getFireControlOffAxisDeg() {
        return ywzj_rvp$fireControlOffAxisDeg;
    }

    @Override
    public boolean ywzj_rvp$disableCrtEffect() {
        return ywzj_rvp$disableCrtEffect;
    }

    @Override
    public boolean ywzj_rvp$opticalSightFollowPitch() {
        return ywzj_rvp$opticalSightFollowPitch;
    }

    @Override
    public boolean ywzj_rvp$followParentPitch() {
        return ywzj_rvp$followParentPitch;
    }

    @Override
    public List<String> ywzj_rvp$getFollowParentOnlyPartUnitIds() {
        return ywzj_rvp$followParentOnlyPartUnitIds;
    }

    @Override
    public List<String> ywzj_rvp$getStructureBoltBones() {
        return ywzj_rvp$structureBoltBones;
    }

    @Override
    public Vec3 ywzj_rvp$getOpticalSightPivot() {
        return ywzj_rvp$opticalSightPivot;
    }

    @Override
    public boolean ywzj_rvp$opticalSightPivotFollowsYaw() {
        return ywzj_rvp$opticalSightPivotFollowsYaw;
    }

    @Override
    public RVP_SightFireDisguiseConfig ywzj_rvp$getSightFireDisguise() {
        return ywzj_rvp$sightFireDisguise;
    }

    @Override
    public RVP_RearDepressionBlockConfig ywzj_rvp$getRearDepressionBlock() {
        return ywzj_rvp$rearDepressionBlock;
    }

    @Override
    public boolean ywzj_rvp$withNightVision() {
        return ywzj_rvp$withNightVision;
    }

    @Override
    public RVP_ThermalImagerType ywzj_rvp$getThermalImagerType() {
        return ywzj_rvp$thermalImagerType;
    }

    @Override
    public float ywzj_rvp$getFocusLockSnapRadius() {
        return ywzj_rvp$focusLockSnapRadius;
    }
}
