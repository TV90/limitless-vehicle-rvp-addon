package org.ywzj.rvp.vehicle;

import com.google.gson.JsonObject;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证 APS 作为反辐射弱辐射源的锁定距离、视场与扇区损坏/交叉覆盖规则。 */
class RVP_ApsRadiationHelperTest {

    /** 构造启用的 APS 探测器配置：指定探测半径与扇区全角（半角为其一半）。 */
    private static BoneApsConfig aps(double detectRadius, double scanFov) {
        JsonObject json = new JsonObject();
        json.addProperty("launcher_part", "aps_launcher");
        json.addProperty("ammo_max", 1);
        json.addProperty("detect_radius", detectRadius);
        json.addProperty("scan_fov", scanFov);
        return BoneApsConfig.parse(json);
    }

    @Test
    void lockDistanceIsTwentyTimesDetectRadiusAndRequiresSeekerFov() {
        Vec3 seekerPos = new Vec3(0, 0, 0);
        Vec3 look = new Vec3(0, 0, 1);
        // 探测半径 32 → 锁定距离硬编码 20 × 32 = 640 格。
        assertTrue(RVP_ApsRadiationHelper.withinLockEnvelope(
                new Vec3(0, 0, 640), seekerPos, look, 40f, 2048f, 32));
        assertFalse(RVP_ApsRadiationHelper.withinLockEnvelope(
                new Vec3(0, 0, 640.5), seekerPos, look, 40f, 2048f, 32));
        // 目标必须在导引头视场内。
        assertFalse(RVP_ApsRadiationHelper.withinLockEnvelope(
                new Vec3(0, 0, -10), seekerPos, look, 40f, 2048f, 32));
        assertFalse(RVP_ApsRadiationHelper.withinLockEnvelope(
                new Vec3(10, 0, 10), seekerPos, look, 40f, 2048f, 32));
        assertTrue(RVP_ApsRadiationHelper.withinLockEnvelope(
                new Vec3(Math.tan(Math.toRadians(30)) * 10, 0, 10), seekerPos, look, 40f, 2048f, 32));
        // 导引头自身扫描半径更短时也不可越过其扫描范围。
        assertFalse(RVP_ApsRadiationHelper.withinLockEnvelope(
                new Vec3(0, 0, 301), seekerPos, look, 40f, 300f, 32));
    }

    @Test
    void sectorDirectionDoesNotCapAtDetectRadius() {
        BoneApsConfig cfg = aps(32, 60);
        Vec3 origin = Vec3.ZERO;
        Vec3 facing = new Vec3(0, 0, 1);
        assertTrue(RVP_ApsRadiationHelper.sectorCoversCarrier(cfg, facing, origin, new Vec3(0, 0, 20)));
        // 扇区覆盖只看向方向，不再把锁定距离限制在 APS 探测半径 32 内。
        assertTrue(RVP_ApsRadiationHelper.sectorCoversCarrier(cfg, facing, origin, new Vec3(0, 0, 33)));
        assertTrue(RVP_ApsRadiationHelper.sectorCoversCarrier(cfg, facing, origin, new Vec3(0, 0, 600)));
        // 半角 30°：28.8° 在内、33° 在外。
        assertTrue(RVP_ApsRadiationHelper.sectorCoversCarrier(cfg, facing, origin, new Vec3(11, 0, 20)));
        assertFalse(RVP_ApsRadiationHelper.sectorCoversCarrier(cfg, facing, origin, new Vec3(13, 0, 20)));
    }

    @Test
    void findVisibleModuleAllowsLongRangeCarrierInsideSectorDirection() {
        BoneApsConfig cfg = aps(32, 120);
        Map<String, BoneApsConfig> devices = Map.of("aps_a", cfg);
        // 运载机位于 300 格外（远超 APS 探测半径 32），方向在扇区内，导引头距辐射源 600 格（< 20×32）。
        assertEquals("aps_a", RVP_ApsRadiationHelper.findVisibleModule(
                devices, bone -> true, bone -> Vec3.ZERO, (bone, c) -> new Vec3(0, 0, 1),
                new Vec3(0, 0, 300), new Vec3(0, 0, 600), new Vec3(0, 0, -1), 40f, 2048f));
        // 运载机在扇区反方向仍不可见。
        assertNull(RVP_ApsRadiationHelper.findVisibleModule(
                devices, bone -> true, bone -> Vec3.ZERO, (bone, c) -> new Vec3(0, 0, 1),
                new Vec3(0, 0, -300), new Vec3(0, 0, 600), new Vec3(0, 0, -1), 40f, 2048f));
    }

    @Test
    void damagedSectorBlocksApsUnlessAdjacentSectorOverlaps() {
        BoneApsConfig narrow = aps(32, 30);
        Map<String, BoneApsConfig> devices = new LinkedHashMap<>();
        devices.put("aps_a", narrow);
        devices.put("aps_b", narrow);
        Vec3 carrierCenter = new Vec3(0, 0, 20);
        Vec3 seekerPos = new Vec3(0, 0, 100);
        Vec3 seekerLook = new Vec3(0, 0, -1);

        // 无交叉：b 扇区朝向 (1,0,1)，与 a 前方相差 45° > 半角 15°，a 损坏后无法由 b 补位。
        assertNull(RVP_ApsRadiationHelper.findVisibleModule(
                devices, bone -> false, bone -> Vec3.ZERO,
                (bone, cfg) -> "aps_a".equals(bone) ? new Vec3(0, 0, 1) : new Vec3(1, 0, 1),
                carrierCenter, seekerPos, seekerLook, 40f, 2048f));
        assertEquals("aps_a", RVP_ApsRadiationHelper.findVisibleModule(
                devices, bone -> true, bone -> Vec3.ZERO,
                (bone, cfg) -> "aps_a".equals(bone) ? new Vec3(0, 0, 1) : new Vec3(1, 0, 1),
                carrierCenter, seekerPos, seekerLook, 40f, 2048f));

        // 有交叉：半角扩到 60°，b 扇区同样覆盖运载机方向，a 损坏后由相邻完好探测器 b 补位。
        BoneApsConfig wide = aps(32, 120);
        Map<String, BoneApsConfig> overlapping = new LinkedHashMap<>();
        overlapping.put("aps_a", wide);
        overlapping.put("aps_b", wide);
        // b 完好且与 a 探测范围交叉，命中 b。
        assertEquals("aps_b", RVP_ApsRadiationHelper.findVisibleModule(
                overlapping, bone -> "aps_b".equals(bone), bone -> Vec3.ZERO,
                (bone, cfg) -> "aps_a".equals(bone) ? new Vec3(0, 0, 1) : new Vec3(1, 0, 1),
                carrierCenter, seekerPos, seekerLook, 40f, 2048f));
    }

    @Test
    void findVisibleModuleAppliesTwentyRadiusLockDistance() {
        BoneApsConfig cfg = aps(32, 120);
        Map<String, BoneApsConfig> devices = Map.of("aps_a", cfg);
        Vec3 carrierCenter = new Vec3(0, 0, 20);
        // 导引头在 640 格内可发现。
        assertEquals("aps_a", RVP_ApsRadiationHelper.findVisibleModule(
                devices, bone -> true, bone -> Vec3.ZERO, (bone, c) -> new Vec3(0, 0, 1),
                carrierCenter, new Vec3(0, 0, 640), new Vec3(0, 0, -1), 40f, 2048f));
        // 超过 20 × 32 = 640 格不可发现。
        assertNull(RVP_ApsRadiationHelper.findVisibleModule(
                devices, bone -> true, bone -> Vec3.ZERO, (bone, c) -> new Vec3(0, 0, 1),
                carrierCenter, new Vec3(0, 0, 641), new Vec3(0, 0, -1), 40f, 2048f));
    }
}
