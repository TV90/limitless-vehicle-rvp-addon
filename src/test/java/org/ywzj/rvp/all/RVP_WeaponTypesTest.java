package org.ywzj.rvp.all;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationLevel;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.guidance.RVP_GuidancePhase;
import org.ywzj.rvp.guidance.RVP_GuidanceRuntimeController;
import org.ywzj.rvp.weapon.data.RVP_EnumFireMode;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_GuidanceData;
import org.ywzj.rvp.weapon.data.RVP_GuidanceDataAdapter;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 覆盖注册回调共用的真实加载入口，避免裸 Gson 测试漏掉加载前的字段转换。 */
class RVP_WeaponTypesTest {

    @BeforeAll
    static void bootstrap() {
        // 调用已有最小环境准备器，使本体武器默认值和注册元信息可独立构造。
        RVP_ProjectileSimulationBootstrap.initialize();
    }

    @Test
    void loadsMainAndTerminalGuidanceAlongsideExistingDefaults() {
        // 调用真实加载入口，确认制导清理不改变开火模式、推进缺省和类型绑定。
        RVP_WeaponData data = parse("""
                {
                  "caliber":30,
                  "projectile_data":{"velocity":3.5,"thrust":500,"motor_burn_time":20},
                  "fire_data":{"fire_mode":"full_auto"},
                  "guidance_data":{
                    "guidance_type":"gps",
                    "terminal_guidance":{"guidance_type":"ir","guidance_start_dist":100}
                  }
                }
                """, RVP_EnumWeaponKind.MISSILE);

        assertEquals(RVP_EnumWeaponKind.MISSILE, data.getWeaponKind());
        assertEquals(RVP_EnumFireMode.FULL_AUTO, data.getFireData().getFireMode());
        assertEquals(3.5f, data.getProjectileVelocity());
        assertTrue(data.getProjectileData().hasRocketEngine());
        assertTrue(data.hasRootCaliberOverride());
        assertEquals(RVP_EnumGuidanceType.GPS, data.getGuidanceData().getGuidanceType());
        assertEquals(RVP_EnumGuidanceType.IR,
                data.getGuidanceData().getTerminalGuidance().getGuidanceType());
    }

    /** 对照真实加载、JSON 写回，以及飞行控制器在两个阶段实际排定的下一次扫描。 */
    @ParameterizedTest(name = "scan_interval_tick 主/末 {0}/{1}，飞行间隔 {2}/{3}")
    @CsvSource({",,2,2", "5,5,5,5", "0,0,1,1", "3,7,3,7"})
    void scanIntervalSurvivesLoadingAndFlight(Integer mainInput, Integer terminalInput,
                                               int mainInterval, int terminalInterval) {
        var json = JsonParser.parseString("""
                {"guidance_data":{"guidance_type":"ARM","terminal_guidance":{
                  "guidance_type":"ARM","guidance_start_tick":20,"retain_main_guidance_until_capture":false}}}
                """).getAsJsonObject();
        var main = json.getAsJsonObject("guidance_data");
        var terminal = main.getAsJsonObject("terminal_guidance");
        String key = "scan_interval_tick";
        if (mainInput != null) main.addProperty(key, mainInput);
        if (terminalInput != null) terminal.addProperty(key, terminalInput);

        // 生产加载器保留缺省，显式零经主、末段各自的 getter 读为 1。
        var data = RVP_WeaponTypes.deserialize(json, RVP_EnumWeaponKind.MISSILE);
        var guidance = data.getGuidanceData();
        assertEquals(mainInput == null ? null : mainInterval, guidance.getScanIntervalTick());
        assertEquals(terminalInput == null ? null : terminalInterval, guidance.getTerminalGuidance().getScanIntervalTick());
        // 活动快照保留可空读数，光学跟踪与发射初始化的既有入口只读主段。
        assertEquals(guidance.getScanIntervalTick(), data.resolveActiveGuidanceConfig(RVP_GuidancePhase.MAIN).scanIntervalTick());
        assertEquals(guidance.getTerminalGuidance().getScanIntervalTick(),
                data.resolveActiveGuidanceConfig(RVP_GuidancePhase.TERMINAL).scanIntervalTick());
        assertEquals(mainInterval, data.resolveGuidanceScanIntervalTick());

        // 写回的两个原字段逐个与输入比对，再用写回的制导配置驱动实体。
        var encoded = GsonUtil.GSON.toJsonTree(new GuidanceJson(guidance)).getAsJsonObject();
        var savedMain = encoded.getAsJsonObject("guidance_data");
        assertEquals(main.get(key), savedMain.get(key));
        assertEquals(terminal.get(key), savedMain.getAsJsonObject("terminal_guidance").get(key));
        var reloaded = RVP_WeaponTypes.deserialize(encoded, RVP_EnumWeaponKind.MISSILE);
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var missile = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), level);
        missile.initFromWeapon(reloaded, RVP_EnumWeaponKind.MISSILE, null, null, new Vec3(0, 100, 0),
                new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, 1));
        // 读取 ARM 实际写入的下一扫描刻，分别检查主段和刚切入的末段。
        missile.tickCount = 10;
        RVP_GuidanceRuntimeController.tick(missile);
        assertEquals(RVP_GuidancePhase.MAIN, missile.getGuidancePhaseState().phase());
        assertEquals(10 + mainInterval, missile.getAntiRadiationNextScanTick());
        missile.tickCount = 20;
        RVP_GuidanceRuntimeController.tick(missile);
        assertEquals(RVP_GuidancePhase.TERMINAL, missile.getGuidancePhaseState().phase());
        assertEquals(20 + terminalInterval, missile.getAntiRadiationNextScanTick());
    }

    @Test
    void rejectsUnsupportedGuidanceStructuresInsteadOfDefaultingToNone() {
        for (String guidance : List.of("[]", "5", "{\"stages\":[]}", "{\"phases\":[]}",
                "{\"guidance_type\":\"GPS\",\"steering_data\":{}}",
                "{\"guidance_type\":\"GPS\",\"human_in_the_loop\":{\"enabled\":true}}")) {
            // 调用真实加载入口，断言无效包装不会被预处理吞掉或改写成无制导配置。
            assertThrows(JsonParseException.class, () -> parse(
                    "{\"guidance_data\":" + guidance + "}", RVP_EnumWeaponKind.MISSILE), guidance);
        }
    }

    @Test
    void requiresExplicitManualGuidanceType() {
        // 调用真实加载入口，独立光学 TV 与显式手控制导各自保持配置类型。
        RVP_WeaponData optical = parse("""
                {"guidance_data":{"guidance_type":"TV","allow_missile_view":true}}
                """, RVP_EnumWeaponKind.MISSILE);
        assertEquals(RVP_EnumGuidanceType.TV, optical.getGuidanceData().getGuidanceType());
        assertTrue(optical.getGuidanceData().allowsMissileView());

        for (String type : List.of("HITL_TV", "HITL_CLOS_TV")) {
            // 调用真实加载入口，确认两种现行手控类型继续接受手控字段。
            RVP_WeaponData manual = parse("""
                    {"guidance_data":{"guidance_type":"%s","hitl_max_control_tick":400}}
                    """.formatted(type), RVP_EnumWeaponKind.MISSILE);
            assertEquals(RVP_EnumGuidanceType.valueOf(type), manual.getGuidanceData().getGuidanceType());
        }
        // 调用真实加载入口，混入手控字段的 TV 必须被类型校验拒绝。
        assertThrows(JsonParseException.class, () -> parse("""
                {"guidance_data":{"guidance_type":"TV","hitl_max_control_tick":400}}
                """, RVP_EnumWeaponKind.MISSILE));
    }

    @Test
    void onlyPlaceRadiusControlsDispenserSpread() {
        for (String field : List.of("radius", "spread_radius")) {
            // 调用真实加载入口，未声明的半径字段不能覆盖现行 place_radius 默认值。
            RVP_WeaponData ignored = parse("""
                    {"dispenser_data":{"%s":9}}
                    """.formatted(field), RVP_EnumWeaponKind.DISPENSER);
            assertEquals(1, ignored.getDispenserData().getPlaceRadius());
        }
        // 调用真实加载入口，现行半径键继续有效，未配推进字段不应自动开启发动机。
        RVP_WeaponData configured = parse("""
                {"dispenser_data":{"place_radius":4,"radius":9,"spread_radius":12}}
                """, RVP_EnumWeaponKind.DISPENSER);
        assertEquals(4, configured.getDispenserData().getPlaceRadius());
        assertFalse(configured.getProjectileData().hasRocketEngine());
    }

    @Test
    void loadsAuthoritativeWeaponsAndCurrentMi28Examples() throws Exception {
        for (Path directory : List.of(Path.of("limitless_vehicle/rvp/data/rvp/weapons"),
                Path.of("docs/examples/mi28_s13_boundary/weapons"))) {
            try (var paths = Files.walk(directory)) {
                List<Path> files = paths.filter(Files::isRegularFile)
                        .filter(path -> path.toString().endsWith(".json")).sorted().toList();
                assertFalse(files.isEmpty(), directory.toString());
                for (Path file : files) {
                    var json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                    RVP_EnumWeaponKind kind = switch (json.get("type").getAsString()) {
                        case "rvp:missile" -> RVP_EnumWeaponKind.MISSILE;
                        case "rvp:rocket" -> RVP_EnumWeaponKind.ROCKET;
                        case "rvp:machinegun" -> RVP_EnumWeaponKind.MACHINEGUN;
                        case "rvp:bomb" -> RVP_EnumWeaponKind.BOMB;
                        case "rvp:torpedo" -> RVP_EnumWeaponKind.TORPEDO;
                        case "rvp:laser" -> RVP_EnumWeaponKind.LASER;
                        case "rvp:dispenser" -> RVP_EnumWeaponKind.DISPENSER;
                        case "rvp:targetingpod" -> RVP_EnumWeaponKind.TARGETING_POD;
                        default -> throw new IllegalArgumentException("非公开武器类型：" + file);
                    };
                    // 调用实际注册解析入口，逐份检查新增校验与当前数据兼容，并保留失败文件路径。
                    RVP_WeaponData data = assertDoesNotThrow(
                            () -> RVP_WeaponTypes.deserialize(json, kind), file.toString());
                    assertEquals(kind, data.getWeaponKind(), file.toString());
                }
            }
        }
    }

    private static RVP_WeaponData parse(String json, RVP_EnumWeaponKind kind) {
        // 调用各武器注册回调共用的解析方法，覆盖预处理和 Gson 适配器的完整链路。
        return RVP_WeaponTypes.deserialize(JsonParser.parseString(json), kind);
    }

    /** 只写回本次对照的制导字段，沿用武器数据的字段适配器。 */
    private record GuidanceJson(
            /** 武器 JSON 中的主段及其嵌套的末段配置。 */
            @SerializedName("guidance_data") @JsonAdapter(RVP_GuidanceDataAdapter.class) RVP_GuidanceData guidance) {}
}
