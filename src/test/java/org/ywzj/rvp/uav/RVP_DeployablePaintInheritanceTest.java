package org.ywzj.rvp.uav;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.client.resource.vehicle.BaseDisplayPojo;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 验证部署子载具涂装后缀提取与同组同后缀涂装匹配规则。 */
class RVP_DeployablePaintInheritanceTest {

    private static BaseDisplayPojo display(String group, String model) {
        BaseDisplayPojo pojo = new BaseDisplayPojo();
        pojo.displayGroup = group == null ? null : new ResourceLocation(group);
        pojo.model = new ResourceLocation(model);
        return pojo;
    }

    private static Map<ResourceLocation, BaseDisplayPojo> pac4Displays() {
        Map<ResourceLocation, BaseDisplayPojo> displays = new LinkedHashMap<>();
        // 与美洲包 PAC4M 发射车 / 雷达车 display JSON 对齐。
        displays.put(new ResourceLocation("rvp_america", "pac4m_tel"),
                display("rvp_america:pac4m_tel", "rvp_america:entity/pac4m_tel_11m"));
        displays.put(new ResourceLocation("rvp_america", "pac4m_tel_gpt"),
                display("rvp_america:pac4m_tel", "rvp_america:entity/pac4m_tel_11m"));
        displays.put(new ResourceLocation("rvp_america", "pac4m_tel_woodland"),
                display("rvp_america:pac4m_tel", "rvp_america:entity/pac4m_tel_11m"));
        displays.put(new ResourceLocation("rvp_america", "pac4m_radar"),
                display("rvp_america:pac4m_radar", "rvp_america:entity/pac4m_radar_11m"));
        displays.put(new ResourceLocation("rvp_america", "pac4m_radar_gpt"),
                display("rvp_america:pac4m_radar", "rvp_america:entity/pac4m_radar_11m"));
        displays.put(new ResourceLocation("rvp_america", "pac4m_radar_woodland"),
                display("rvp_america:pac4m_radar", "rvp_america:entity/pac4m_radar_11m"));
        return displays;
    }

    @Test
    void extractsTrailingUnderscoreLetterSuffix() {
        assertEquals("_gpt", RVP_DeployablePaintInheritance.paintSuffix(
                new ResourceLocation("rvp_america:pac4m_tel_gpt")));
        assertEquals("_woodland", RVP_DeployablePaintInheritance.paintSuffix(
                new ResourceLocation("rvp_america:pac4m_radar_woodland")));
        // 普通涂装也按规则取最后一组 _字母。
        assertEquals("_tel", RVP_DeployablePaintInheritance.paintSuffix(
                new ResourceLocation("rvp_america:pac4m_tel")));
        assertEquals("_camo", RVP_DeployablePaintInheritance.paintSuffix(
                new ResourceLocation("rvp_asia:ztz99b_digital_camo")));
        assertNull(RVP_DeployablePaintInheritance.paintSuffix(new ResourceLocation("rvp:ztz99b")));
        assertNull(RVP_DeployablePaintInheritance.paintSuffix(new ResourceLocation("rvp:abc_123")));
        assertNull(RVP_DeployablePaintInheritance.paintSuffix(new ResourceLocation("rvp:abc_gpt2")));
        assertNull(RVP_DeployablePaintInheritance.paintSuffix(null));
    }

    @Test
    void childInheritsSameSuffixPaintInSameGroup() {
        Map<ResourceLocation, BaseDisplayPojo> displays = pac4Displays();
        ResourceLocation child = new ResourceLocation("rvp_america:pac4m_radar");
        assertEquals(new ResourceLocation("rvp_america:pac4m_radar_gpt"),
                RVP_DeployablePaintInheritance.resolveChildDisplayId("_gpt", child, displays));
        assertEquals(new ResourceLocation("rvp_america:pac4m_radar_woodland"),
                RVP_DeployablePaintInheritance.resolveChildDisplayId("_woodland", child, displays));
    }

    @Test
    void childFallsBackToNormalPaintWhenSuffixMissing() {
        Map<ResourceLocation, BaseDisplayPojo> displays = pac4Displays();
        ResourceLocation child = new ResourceLocation("rvp_america:pac4m_radar");
        // 母车普通涂装 pac4m_tel 的后缀为 _tel，雷达车没有 _tel 变体 → 保持普通涂装。
        assertNull(RVP_DeployablePaintInheritance.resolveChildDisplayId("_tel", child, displays));
        // 同组也没有 _desert 涂装。
        assertNull(RVP_DeployablePaintInheritance.resolveChildDisplayId("_desert", child, displays));
        // 子载具基础显示未配置 display_group 时，有效显示组按本体规则回落到 model 路径。
        Map<ResourceLocation, BaseDisplayPojo> noGroup = new LinkedHashMap<>();
        noGroup.put(new ResourceLocation("rvp", "child"),
                display(null, "rvp:entity/child"));
        noGroup.put(new ResourceLocation("rvp", "child_gpt"),
                display("rvp:entity/child", "rvp:entity/child"));
        assertEquals(new ResourceLocation("rvp", "child_gpt"),
                RVP_DeployablePaintInheritance.resolveChildDisplayId("_gpt",
                        new ResourceLocation("rvp", "child"), noGroup));
    }

    @Test
    void childIgnoresOtherGroupOrUnknownDisplays() {
        Map<ResourceLocation, BaseDisplayPojo> displays = pac4Displays();
        // 子载具 ID 不存在 / 后缀不存在都保持普通涂装。
        assertNull(RVP_DeployablePaintInheritance.resolveChildDisplayId("_gpt",
                new ResourceLocation("rvp_america:unknown_child"), displays));
        assertNull(RVP_DeployablePaintInheritance.resolveChildDisplayId("_gpt",
                new ResourceLocation("rvp_america:pac4m_radar"), Map.of()));
    }
}
