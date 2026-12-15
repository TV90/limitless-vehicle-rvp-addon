package org.ywzj.rvp.uav;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.ywzj.vehicle.client.resource.vehicle.BaseDisplayPojo;
import org.ywzj.vehicle.resource.VehiclePackLoader;

import java.util.Comparator;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 部署带涂装子载具时的涂装继承规则。
 *
 * <p>母车当前显示 ID 路径从末尾匹配最后一组“_ + 字母”作为涂装后缀（如
 * {@code pac4m_tel_gpt} → {@code _gpt}）；若被部署的子载具在同显示组内存在同后缀涂装，
 * 则子载具直接使用该涂装显示 ID，否则保持普通涂装（不修改默认显示 ID）。</p>
 */
public final class RVP_DeployablePaintInheritance {

    /** 从显示 ID 路径尾部提取最后一组“_ + 字母”的涂装后缀。 */
    private static final Pattern PAINT_SUFFIX = Pattern.compile("_([A-Za-z]+)$");

    /** 服务端显示定义缓存：部署属于低频操作，缓存全包 display/vehicle 扫描结果。 */
    private static volatile Map<ResourceLocation, BaseDisplayPojo> displayCache;

    private RVP_DeployablePaintInheritance() {
    }

    /** 数据包重载后清空显示定义缓存，下次部署重新扫描载具包。 */
    public static void clearCache() {
        displayCache = null;
    }

    /**
     * 解析子载具应继承的涂装显示 ID。
     *
     * @param parentDisplayId 母车当前显示 ID（含可选涂装后缀）
     * @param childVehicleId  子载具载具 ID（默认显示 ID 与载具 ID 相同）
     * @return 命中的子载具同后缀涂装显示 ID；无匹配返回 null，调用方保持子载具普通涂装
     */
    @Nullable
    public static ResourceLocation resolveChildDisplayId(@Nullable ResourceLocation parentDisplayId,
                                                         @Nullable ResourceLocation childVehicleId) {
        if (parentDisplayId == null || childVehicleId == null) {
            return null;
        }
        String suffix = paintSuffix(parentDisplayId);
        if (suffix == null) {
            return null;
        }
        return resolveChildDisplayId(suffix, childVehicleId, displays());
    }

    /** 提取显示 ID 路径末尾的涂装后缀（包含下划线），不匹配返回 null。 */
    @Nullable
    static String paintSuffix(@Nullable ResourceLocation displayId) {
        if (displayId == null) {
            return null;
        }
        Matcher matcher = PAINT_SUFFIX.matcher(displayId.getPath());
        return matcher.find() ? matcher.group() : null;
    }

    /**
     * 在给定显示定义表中查找子载具同后缀涂装。
     * 优先匹配标准的 {@code <子载具ID后缀路径><后缀>}，否则在同显示组中遍历末尾同后缀的显示 ID。
     */
    @Nullable
    static ResourceLocation resolveChildDisplayId(String suffix, ResourceLocation childVehicleId,
                                                   @Nullable Map<ResourceLocation, BaseDisplayPojo> displays) {
        if (suffix == null || suffix.isEmpty() || childVehicleId == null
                || displays == null || displays.isEmpty()) {
            return null;
        }
        // 调用载具包显示定义：子载具基础显示按载具 ID 查找，缺省显示组对齐本体 BaseDisplay.getDisplayGroup()（回落 model 路径）。
        BaseDisplayPojo childBase = displays.get(childVehicleId);
        ResourceLocation childGroup = childBase == null ? null
                : (childBase.displayGroup != null ? childBase.displayGroup : childBase.model);
        // 优先构造标准的 <子载具显示路径>_xxx 涂装 ID，命中且属于子载具同一显示组时直接使用。
        ResourceLocation expected = ResourceLocation.tryParse(
                childVehicleId.getNamespace() + ":" + childVehicleId.getPath() + suffix);
        if (expected != null && displays.containsKey(expected)
                && (childGroup == null || belongsToGroup(displays.get(expected), childGroup))) {
            return expected;
        }
        if (childGroup == null) {
            return null;
        }
        // 遍历子载具同组显示变体，选择路径以相同后缀结尾的涂装（排序保证结果确定）。
        return displays.entrySet().stream()
                .filter(entry -> belongsToGroup(entry.getValue(), childGroup))
                .filter(entry -> entry.getKey().getPath().endsWith(suffix)
                        && entry.getKey().getPath().length() > suffix.length())
                .map(Map.Entry::getKey)
                .sorted(Comparator.comparing(ResourceLocation::toString))
                .findFirst()
                .orElse(null);
    }

    private static boolean belongsToGroup(@Nullable BaseDisplayPojo display, ResourceLocation group) {
        if (display == null || group == null) {
            return false;
        }
        // 与本体一致：display_group 未配置时有效组为 model 路径。
        ResourceLocation actualGroup = display.displayGroup != null ? display.displayGroup : display.model;
        return group.equals(actualGroup);
    }

    /** 懒加载全包显示定义；仅在首次部署时扫描一次。 */
    private static Map<ResourceLocation, BaseDisplayPojo> displays() {
        Map<ResourceLocation, BaseDisplayPojo> cache = displayCache;
        if (cache == null) {
            synchronized (RVP_DeployablePaintInheritance.class) {
                cache = displayCache;
                if (cache == null) {
                    // 调用本体载具包扫描入口：读取各包 display/vehicle JSON（仅需 display_group/model 等基础字段）。
                    cache = VehiclePackLoader.INSTANCE.scanVehicleDisplayDefinitions();
                    displayCache = cache;
                }
            }
        }
        return cache;
    }
}
