package org.ywzj.rvp.config;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 挂架配置索引必须保持原配置顺序并只返回当前挂点/武器对应候选。 */
class RVP_CustomMountConfigCacheTest {
    @AfterEach
    void clear() {
        RVP_CustomMountConfigCache.replace(Map.of());
    }

    @Test
    void indexReturnsOnlySelectedPartAndWeaponInOriginalOrder() {
        ResourceLocation vehicleId = id("rvp:test_jet");
        ResourceLocation pl12 = id("rvp:pl_12");
        ResourceLocation pl15 = id("rvp:pl_15");
        RVP_CustomMountConfig a1 = config("station_a", pl12, "model_a1", 0, false);
        RVP_CustomMountConfig a2 = config("station_a", pl12, "model_a2", 1, true);
        RVP_CustomMountConfig a3 = config("station_a", pl15, "model_a3", 2, false);
        RVP_CustomMountConfig b1 = config("station_b", pl15, "model_b1", 3, false);
        RVP_CustomMountConfigCache.replace(Map.of(vehicleId, List.of(a1, a2, a3, b1)));

        assertEquals(List.of(a1, a2), RVP_CustomMountConfigCache.forPartAndWeapon(vehicleId, "station_a", pl12));
        assertEquals(List.of(a3), RVP_CustomMountConfigCache.forPartAndWeapon(vehicleId, "station_a", pl15));
        assertEquals(List.of(b1), RVP_CustomMountConfigCache.forPartAndWeapon(vehicleId, "station_b", pl15));
        assertEquals(List.of(), RVP_CustomMountConfigCache.forPartAndWeapon(vehicleId, "station_b", pl12));
        assertEquals(List.of(), RVP_CustomMountConfigCache.forPartAndWeapon(vehicleId, "missing", pl12));
        assertEquals(List.of(), RVP_CustomMountConfigCache.forPartAndWeapon(id("rvp:other"), "station_a", pl12));
        assertEquals(List.of("station_a", "station_b"), List.copyOf(RVP_CustomMountConfigCache.partUnitIds(vehicleId)));
        assertEquals(List.of(a1, a2, a3, b1), RVP_CustomMountConfigCache.get(vehicleId));
    }

    private static RVP_CustomMountConfig config(String partUnit, ResourceLocation weaponId, String model,
                                                int order, boolean replaceWeaponDisplay) {
        return new RVP_CustomMountConfig(
                partUnit,
                "attach_bone",
                "",
                weaponId,
                id("rvp:" + model),
                id("rvp:test_texture"),
                List.of("rack"),
                List.of("missile1"),
                replaceWeaponDisplay,
                1,
                order,
                RVP_CustomMountConfig.Vec3fConfig.ZERO,
                RVP_CustomMountConfig.Vec3fConfig.ZERO,
                RVP_CustomMountConfig.Vec3fConfig.ONE,
                List.of("shoot_bone"),
                false
        );
    }

    private static ResourceLocation id(String value) {
        return ResourceLocation.tryParse(value);
    }
}
