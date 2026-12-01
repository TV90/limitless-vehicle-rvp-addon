package org.ywzj.rvp.all;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_GuidanceDataHITL;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 通过真实武器加载入口验证 Mi-28 示例的制导意图与本目录引用闭合。 */
class RVP_Mi28BoundaryExamplesTest {
    /** 现行配置示例目录；不读取运行沙盒或修改权威包。 */
    private static final Path EXAMPLES = Path.of("docs/examples/mi28_s13_boundary");
    /** 十枚可挂载测试弹的预期主制导；文件名不代表已接入的子母弹效果。 */
    private static final Map<String, RVP_EnumGuidanceType> MAIN_GUIDANCE = Map.of(
            "mi28_s13_t01_cluster", RVP_EnumGuidanceType.ARH,
            "mi28_s13_t02_staged", RVP_EnumGuidanceType.IR,
            "mi28_s13_t03_starburst", RVP_EnumGuidanceType.SARH,
            "mi28_s13_t04_impact_split", RVP_EnumGuidanceType.HITL_CLOS_TV,
            "mi28_s13_t05_prox_bloom", RVP_EnumGuidanceType.ARM,
            "mi28_s13_t06_salvo", RVP_EnumGuidanceType.HITL_CLOS_TV,
            "mi28_s13_t07_dual", RVP_EnumGuidanceType.GPS,
            "mi28_s13_t08_smoke_line", RVP_EnumGuidanceType.HITL_TV,
            "mi28_s13_t09_decoy", RVP_EnumGuidanceType.NONE,
            "mi28_s13_t10_ground_disp", RVP_EnumGuidanceType.GPS);

    @BeforeAll
    static void initializeWeaponDefaults() {
        // 调用已有最小测试环境，准备本体武器默认值及生产注册元信息。
        RVP_ProjectileSimulationBootstrap.initialize();
    }

    @Test
    void examplesLoadWithTheirIntendedGuidanceAndFireGate() throws Exception {
        // 调用真实加载入口读取全部示例，防止未识别的制导对象悄悄回退为 NONE。
        Map<String, RVP_WeaponData> weapons = readWeapons();
        assertEquals(19, weapons.size());
        for (var entry : weapons.entrySet()) {
            // 调用模型访问器，核对实际绑定的制导类型与发射锁定门。
            var guidance = entry.getValue().getGuidanceData();
            assertEquals(MAIN_GUIDANCE.getOrDefault(entry.getKey(), RVP_EnumGuidanceType.NONE),
                    guidance.getGuidanceType(), entry.getKey());
            if (MAIN_GUIDANCE.containsKey(entry.getKey())) {
                assertEquals(entry.getKey().equals("mi28_s13_t02_staged"),
                        entry.getValue().isRequireLock(), entry.getKey());
            }
            if (guidance instanceof RVP_GuidanceDataHITL hitl) {
                // 调用手控参数访问器，确认所选 HITL 类型确实保留可用控制距离和时长。
                assertTrue(hitl.getHitlMaxControlDist() > 0, entry.getKey());
                assertTrue(hitl.getHitlMaxControlTick() > 0, entry.getKey());
                assertFalse(hitl.getHitlVideoModes().isEmpty(), entry.getKey());
            }
        }
        // 调用末段模型访问器，保证 GPS→IR 示例的切段条件和类型仍被现行模型消费。
        var terminal = weapons.get("mi28_s13_t10_ground_disp").getGuidanceData().getTerminalGuidance();
        assertNotNull(terminal);
        assertEquals(RVP_EnumGuidanceType.IR, terminal.getGuidanceType());
        assertEquals(120f, terminal.getGuidanceStartDist());
    }

    @Test
    void mountAndPayloadReferencesResolveWithinTheExampleDirectory() throws Exception {
        // 调用同一加载入口，所有引用均基于实际解析成功的示例建立。
        Map<String, RVP_WeaponData> weapons = readWeapons();
        var mounted = new HashSet<String>();
        for (var element : JsonParser.parseString(Files.readString(
                EXAMPLES.resolve("mi28_rocket_mount_snippet.json"))).getAsJsonArray()) {
            var id = new ResourceLocation(element.getAsJsonObject().get("id").getAsString());
            assertEquals("rvp", id.getNamespace());
            assertTrue(weapons.containsKey(id.getPath()), id.toString());
            assertTrue(mounted.add(id.getPath()), "重复挂载示例 " + id);
        }
        assertEquals(MAIN_GUIDANCE.keySet(), mounted);
        for (var entry : weapons.entrySet()) {
            // 调用释放配置与载荷解析器，核对既有辅助链的目标文件和继续释放许可。
            for (var release : entry.getValue().getSubmunitionData().getReleases()) {
                for (var payload : release.getPayloads()) {
                    var id = payload.resolveWeaponId(new ResourceLocation("rvp", entry.getKey()));
                    assertNotNull(id, entry.getKey());
                    assertEquals("rvp", id.getNamespace());
                    assertTrue(weapons.containsKey(id.getPath()), id.toString());
                    if (weapons.get(id.getPath()).getSubmunitionData().isEnabled()) {
                        assertTrue(payload.isAllowSubmunition(), id.toString());
                    }
                }
            }
        }
    }

    /** 走生产反序列化及预处理，避免只测裸 Gson 而漏掉实际加载行为。 */
    private static Map<String, RVP_WeaponData> readWeapons() throws Exception {
        var weapons = new HashMap<String, RVP_WeaponData>();
        try (var paths = Files.list(EXAMPLES.resolve("weapons"))) {
            for (Path path : paths.filter(file -> file.toString().endsWith(".json")).toList()) {
                JsonObject root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                var kind = switch (root.get("type").getAsString()) {
                    case "rvp:missile" -> RVP_EnumWeaponKind.MISSILE;
                    case "rvp:rocket" -> RVP_EnumWeaponKind.ROCKET;
                    default -> throw new IllegalArgumentException("示例武器类型不受支持：" + path);
                };
                // 调用生产加载器，与武器类型注册使用同一个解析入口。
                weapons.put(path.getFileName().toString().replace(".json", ""),
                        RVP_WeaponTypes.deserialize(root, kind));
            }
        }
        return weapons;
    }
}
