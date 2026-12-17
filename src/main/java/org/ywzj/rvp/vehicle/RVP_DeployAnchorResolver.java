package org.ywzj.rvp.vehicle;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.model.BedrockBone;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.model.BedrockModel;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.ywzj.rvp.config.RVP_VehicleExtendedConfigManager;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;

/**
 * 服务端贴载具弹体的部件/骨骼锚点解析与位置换算。
 *
 * <p>优先按 {@link PartUnit#getRenderBoneName()} 匹配未分离部件；未匹配时再按结构模型骨名匹配，
 * 通过部件 {@code structureGroup} 与结构模型子骨顺序定位到具体骨组。部件与结构骨均未匹配返回 null，
 * 由调用方回退整车局部锚点。世界坐标换算与本体的 {@code PartUnit#worldPositionWithGroupRot} 同口径。</p>
 */
public final class RVP_DeployAnchorResolver {
    /** 解析后的部件锚点：部件序号、部件 ID 与可选结构骨名（null 表示使用部件根 structureGroup）。 */
    public record PartAnchor(int partIndex, String partId, @Nullable String structureBone) {}

    private RVP_DeployAnchorResolver() {}

    /** 按客户端命中骨名解析宿主上的部件锚点；找不到返回 null。 */
    @Nullable
    public static PartAnchor resolve(AbstractVehicle host, @Nullable String anchorBoneName) {
        if (host == null || anchorBoneName == null || anchorBoneName.isBlank()) {
            return null;
        }
        // 调用载具部件表：优先匹配未分离且带结构组的部件渲染骨名。
        for (PartUnit<?> part : host.getPartUnits()) {
            if (part == null || part.isDetached() || part.getStructureGroup() == null) {
                continue;
            }
            if (anchorBoneName.equals(part.getRenderBoneName())) {
                return new PartAnchor(part.getIndex(), part.getId(), null);
            }
        }
        // 调用载具扩展配置与本体结构模型：按结构骨（含子骨）反查所属部件与骨组路径。
        BedrockModel model = structureModel(host);
        if (model == null) {
            return null;
        }
        String boneName = resolveStructureBoneName(model, anchorBoneName);
        if (boneName == null) {
            return null;
        }
        BedrockBone target = model.getBoneMap().get(boneName);
        if (target == null) {
            return null;
        }
        for (PartUnit<?> part : host.getPartUnits()) {
            if (part == null || part.isDetached() || part.getStructureGroup() == null || part.getData() == null) {
                continue;
            }
            String rootName = part.getData().getStructureBone();
            BedrockBone root = rootName == null ? null : model.getBoneMap().get(rootName);
            if (root == null || !isAncestorOrSelf(root, target)) {
                continue;
            }
            if (findGroup(part.getStructureGroup(), root, target) != null) {
                return new PartAnchor(part.getIndex(), part.getId(), boneName);
            }
        }
        return null;
    }

    /** 解析锚点当前对应的 world 骨组；部件已分离/移除或结构骨缺失返回 null。 */
    @Nullable
    public static VehicleCubeGroup resolveGroup(AbstractVehicle host, int partIndex, @Nullable String partId,
                                                @Nullable String structureBone) {
        if (host == null) {
            return null;
        }
        PartUnit<?> part = resolvePart(host, partIndex, partId);
        if (part == null || part.isDetached() || part.getStructureGroup() == null) {
            return null;
        }
        if (structureBone == null || structureBone.isBlank()) {
            return part.getStructureGroup();
        }
        BedrockModel model = structureModel(host);
        if (model == null || part.getData() == null) {
            return null;
        }
        String rootName = part.getData().getStructureBone();
        BedrockBone root = rootName == null ? null : model.getBoneMap().get(rootName);
        BedrockBone target = model.getBoneMap().get(structureBone);
        if (root == null || target == null || !isAncestorOrSelf(root, target)) {
            return null;
        }
        return findGroup(part.getStructureGroup(), root, target);
    }

    /** 按骨组当前变换把局部锚点偏移换算为世界坐标；与本体 structureGroup/vehicle 变换口径一致。 */
    public static Vec3 worldPosition(AbstractVehicle host, VehicleCubeGroup group, Vec3 localOffset) {
        // 调用骨组全局变换：把骨局部偏移旋转到模型空间并叠加当前部件枢轴。
        Vec3 modelPoint = group.globalTransform(localOffset, true).offset();
        Vec3 center = host.centerOffset == null ? Vec3.ZERO : host.centerOffset;
        // 调用本体姿态四元数与坐标口径：模型点先去掉车体中心偏移，再随载具旋转并回到世界原点。
        Vector3f rotated = host.rotYXZ().transform(modelPoint.subtract(center).toVector3f());
        return host.position().add(center).add(rotated.x, rotated.y, rotated.z);
    }

    /** 读档恢复时按部件序号优先、部件 ID 兜底查找宿主部件；ID 不匹配时拒绝该序号。 */
    @Nullable
    private static PartUnit<?> resolvePart(AbstractVehicle host, int partIndex, @Nullable String partId) {
        PartUnit<?> part = host.getPartUnit(partIndex).orElse(null);
        if (part != null && (partId == null || partId.isBlank() || partId.equals(part.getId()))) {
            return part;
        }
        if (partId != null && !partId.isBlank()) {
            return host.getPartUnit(partId).orElse(null);
        }
        return null;
    }

    /** 读取载具扩展配置指向的真实结构模型；配置缺失时返回 null。 */
    @Nullable
    private static BedrockModel structureModel(AbstractVehicle host) {
        var modelId = RVP_VehicleExtendedConfigManager.INSTANCE.get(host).structureModel();
        return modelId == null ? null : CommonAssetsManager.structureModelManager().getStructureModel(modelId).orElse(null);
    }

    /** 结构模型骨名解析：先精确匹配；兼容未配置 render_bone 的显示模型主炮塔 $weapon0 系列骨名。 */
    @Nullable
    private static String resolveStructureBoneName(BedrockModel model, String anchorBoneName) {
        if (model.getBoneMap().containsKey(anchorBoneName)) {
            return anchorBoneName;
        }
        if (anchorBoneName.startsWith("$weapon0")) {
            String suffix = anchorBoneName.substring("$weapon0".length());
            boolean barrel = suffix.startsWith("_0") || suffix.startsWith("_1");
            String candidate = barrel ? "turret_barrel" : "turret";
            if (model.getBoneMap().containsKey(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /** 沿结构模型父子骨链判断 root 是否为 target 本身或祖先。 */
    private static boolean isAncestorOrSelf(BedrockBone root, BedrockBone target) {
        for (BedrockBone bone = target; bone != null; bone = bone.parent) {
            if (bone == root) {
                return true;
            }
        }
        return false;
    }

    /** 按本体与结构模型一致的 children 顺序，把结构骨映射到部件 structureGroup 树上的组。 */
    @Nullable
    private static VehicleCubeGroup findGroup(VehicleCubeGroup group, BedrockBone bone, BedrockBone target) {
        if (bone == target) {
            return group;
        }
        int index = 0;
        for (BedrockBone child : bone.getChildren()) {
            if (index < group.children.size()) {
                VehicleCubeGroup found = findGroup(group.children.get(index), child, target);
                if (found != null) {
                    return found;
                }
            }
            index++;
        }
        return null;
    }
}
