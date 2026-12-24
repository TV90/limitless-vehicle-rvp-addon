package org.ywzj.rvp.config;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class RVP_CustomMountConfigCache {

    private static Map<ResourceLocation, List<RVP_CustomMountConfig>> CONFIGS = Map.of();
    /** 按挂点与武器预分组，渲染时只取当前选中武器对应的候选，不再扫描整张挂架表。 */
    private static Map<ResourceLocation, Indexed> INDEX = Map.of();

    private record Indexed(Map<String, Map<ResourceLocation, List<RVP_CustomMountConfig>>> byPartAndWeapon,
                           Set<String> partUnitIds) {}

    private RVP_CustomMountConfigCache() {}

    public static void replace(Map<ResourceLocation, List<RVP_CustomMountConfig>> configs) {
        CONFIGS = Map.copyOf(configs);
        Map<ResourceLocation, Indexed> index = new HashMap<>();
        for (Map.Entry<ResourceLocation, List<RVP_CustomMountConfig>> entry : CONFIGS.entrySet()) {
            Map<String, Map<ResourceLocation, List<RVP_CustomMountConfig>>> byPart = new LinkedHashMap<>();
            for (RVP_CustomMountConfig config : entry.getValue()) {
                byPart.computeIfAbsent(config.partUnitId(), ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(config.weaponId(), ignored -> new ArrayList<>())
                        .add(config);
            }
            Map<String, Map<ResourceLocation, List<RVP_CustomMountConfig>>> immutableByPart = new LinkedHashMap<>();
            for (Map.Entry<String, Map<ResourceLocation, List<RVP_CustomMountConfig>>> partEntry : byPart.entrySet()) {
                Map<ResourceLocation, List<RVP_CustomMountConfig>> weapons = new LinkedHashMap<>();
                for (Map.Entry<ResourceLocation, List<RVP_CustomMountConfig>> weaponEntry : partEntry.getValue().entrySet()) {
                    weapons.put(weaponEntry.getKey(), List.copyOf(weaponEntry.getValue()));
                }
                immutableByPart.put(partEntry.getKey(), Collections.unmodifiableMap(weapons));
            }
            index.put(entry.getKey(), new Indexed(Collections.unmodifiableMap(immutableByPart),
                    Collections.unmodifiableSet(new LinkedHashSet<>(byPart.keySet()))));
        }
        INDEX = Map.copyOf(index);
    }

    @NotNull
    public static List<RVP_CustomMountConfig> get(ResourceLocation vehicleId) {
        if (vehicleId == null) {
            return List.of();
        }
        return CONFIGS.getOrDefault(vehicleId, List.of());
    }

    @NotNull
    public static Map<ResourceLocation, List<RVP_CustomMountConfig>> all() {
        return CONFIGS;
    }

    /** 只返回该挂点当前武器对应的候选挂架配置；其它武器方案不参与每帧筛选。 */
    @NotNull
    public static List<RVP_CustomMountConfig> forPartAndWeapon(ResourceLocation vehicleId,
                                                               String partUnitId,
                                                               ResourceLocation weaponId) {
        if (vehicleId == null || partUnitId == null || weaponId == null) {
            return List.of();
        }
        Indexed indexed = INDEX.get(vehicleId);
        if (indexed == null) {
            return List.of();
        }
        Map<ResourceLocation, List<RVP_CustomMountConfig>> weapons = indexed.byPartAndWeapon().get(partUnitId);
        return weapons == null ? List.of() : weapons.getOrDefault(weaponId, List.of());
    }

    /** 该车载具配置涉及的全部挂点 ID，顺序与配置首次出现顺序一致。 */
    @NotNull
    public static Set<String> partUnitIds(ResourceLocation vehicleId) {
        if (vehicleId == null) {
            return Set.of();
        }
        Indexed indexed = INDEX.get(vehicleId);
        return indexed == null ? Set.of() : indexed.partUnitIds();
    }
}
