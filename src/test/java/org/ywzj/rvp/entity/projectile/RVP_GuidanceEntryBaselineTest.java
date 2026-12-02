package org.ywzj.rvp.entity.projectile;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.ywzj.rvp.projectile.simulation.RVP_ProjectileSimulationScenario;
import org.ywzj.rvp.projectile.simulation.RVP_ProjectileSimulationWeapon;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** 两个观测适配入口各自对照改前固定输出，避免共用执行器同时偏移却互相对得上。 */
class RVP_GuidanceEntryBaselineTest {
    /** 输入仍由现有武器文件解析器读取，不修改权威载具包。 */
    @TempDir Path temporary;
    /** 沿用逐刻轨迹固定样本的分量精度。 */
    private static final double EPSILON = 1.0E-9;
    /** 定时引信在第 12 刻运动前结束工作台曲线，因此固定第 0～11 刻。 */
    private static final int LAST_TICK = 11;

    @ParameterizedTest(name = "{0}")
    @CsvSource({"entity,missile,IR", "point,missile,GPS", "direct,missile,LBR", "bomb,bomb,IR"})
    void normalObservationEntriesKeepTheirOwnBaseline(String name, String kind, String guidance) throws Exception {
        String json = """
                {"type":"rvp:%s","life":1000,
                 "projectile_data":{"velocity":5,"gravity":-0.04,"drag":0.01,
                    "has_rocket_engine":true,"mass":100,"fuel_mass":10,"thrust":5,
                    "motor_burn_time":8,"ignition_delay_tick":2,"inherit_vehicle_velocity":true,
                    "turning_factor":{"[[0,inf]]":0.3}},
                 "guidance_data":{"guidance_type":"%s","max_guidance_angle":180,
                    "predict_target_pos":true,"predict_target_pos_start_tick":0,
                    "ppn_lead_feedforward_ticks":0},"fuse_data":{"delay_tick":12}}
                """.formatted(kind, guidance);
        Files.writeString(temporary.resolve("probe.json"), json);
        // 调用既有生产配置解析夹具，保留弹种与物理数据的真实初始化。
        var weapon = RVP_ProjectileSimulationWeapon.read(temporary, "rvp:probe");
        var actual = new JsonObject();
        actual.add("input", weapon.source());
        actual.add("workshop", workshop(weapon));
        actual.add("simulation", simulation(name, weapon));
        // 实际输出只写 build；测试始终只读期望文件，禁止用改后输出自动更新基线。
        Path output = Path.of("build/guidance-20261202-intent/entry-actual", name + ".json");
        Files.createDirectories(output.getParent());
        Files.writeString(output, new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(actual) + "\n");
        try (var stream = getClass().getResourceAsStream("/guidance/intent-entry-baseline.json")) {
            assertNotNull(stream, "缺少只读入口基线；实际输出见 " + output);
            var baseline = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            assertTrue(baseline.has(name), "尚未固定改前入口基线 " + name + "；实际输出见 " + output);
            assertJson(baseline.get(name), actual, name);
        }
    }

    /** 只从公开 advance 进入，实际调用工作台自己的 observe；断言仅读取公开曲线。 */
    private static JsonObject workshop(RVP_ProjectileSimulationWeapon weapon) {
        var level = RVP_ProjectileSimulationLevel.create(64, null);
        // 调用既有环境夹具提供确定随机源；弹体构造和制导不替换。
        RVP_ProjectileSimulationBootstrap.write(Level.class, level, "random", RandomSource.create(721));
        var trajectory = new RVP_WorkshopTrajectory(level, weapon.data(), 100, 1);
        var curve = trajectory.advance(Long.MAX_VALUE);
        assertNotNull(curve);
        assertEquals(LAST_TICK + 1, curve.points().size());
        assertSame(curve, trajectory.advance(0), "结束后读取不得再推进飞行");
        var result = new JsonObject();
        var points = new JsonArray();
        for (var point : curve.points()) {
            var value = new JsonObject();
            value.addProperty("distance", point.distance());
            value.addProperty("speed", point.speed());
            value.addProperty("pulse", point.pulse());
            points.add(value);
        }
        result.add("points", points);
        var marks = new JsonArray();
        for (var mark : curve.marks()) {
            var value = new JsonObject();
            value.addProperty("sample", mark.sample());
            value.addProperty("key", mark.key());
            marks.add(value);
        }
        result.add("marks", marks);
        result.addProperty("peak", curve.peak());
        assertEquals("end", curve.marks().get(curve.marks().size() - 1).key());
        assertTrue(curve.marks().stream().anyMatch(mark -> mark.key().equals("ignition")));
        assertTrue(curve.marks().stream().anyMatch(mark -> mark.key().equals("burnout")));
        return result;
    }

    /** 只从正常 step 进入，实际调用仿真的 observeTarget；逐刻记录目标和实体原始运动值。 */
    private static JsonArray simulation(String name, RVP_ProjectileSimulationWeapon weapon) {
        var scene = new RVP_ProjectileSimulationScenario();
        scene.id = "intent-entry-" + name; scene.name = "意图执行入口基线"; scene.weapon = "rvp:probe";
        scene.position = new double[]{0, 100, 0}; scene.target = new double[]{0, 100, 1500};
        scene.vehicleVelocity = new double[]{0, 0, 20};
        var flight = new RVP_ProjectileEntitySimulation(weapon.data(), weapon.kind(), scene);
        var frames = new JsonArray();
        frames.add(frame(flight));
        for (int tick = 1; tick <= LAST_TICK; tick++) {
            flight.step();
            assertTrue(flight.guidanceAppliedLastTick(), name + " 第 " + tick + " 刻必须实际执行制导");
            assertEquals(guidanceName(name), flight.entity().getActiveSourceType().name());
            assertEquals(name.equals("direct"), flight.entity().rvp$guidanceWireDirectApplied());
            frames.add(frame(flight));
        }
        return frames;
    }

    /** 三类意图的源名独立列出，避免把输入字段本身当成观测结果。 */
    private static String guidanceName(String name) {
        return switch (name) { case "point" -> "GPS"; case "direct" -> "LBR"; default -> "IR"; };
    }

    /** 保存当前目标、制导点、最后记忆和运动历史，拒绝只比较速度曲线的弱断言。 */
    private static JsonObject frame(RVP_ProjectileEntitySimulation flight) {
        var body = flight.entity();
        var snapshot = flight.snapshot();
        var motion = body.getGuidanceTargetMotion();
        var value = new JsonObject();
        value.addProperty("tick", snapshot.flightTick());
        value.add("position", vector(snapshot.position()));
        value.add("velocity", vector(snapshot.velocity()));
        // 原始姿态为 float；先无损提升为 double，避免 JSON 缩短小数后与 1e-9 断言产生夹具误差。
        value.addProperty("xRot", (double) snapshot.xRot()); value.addProperty("yRot", (double) snapshot.yRot());
        value.addProperty("hasTargetEntity", body.getTargetEntity() != null);
        value.add("targetPos", vector(body.getTargetPos()));
        value.add("lastGuidancePos", vector(body.getLastGuidancePos()));
        value.add("motionPosition", vector(motion.position()));
        value.add("motionVelocity", vector(motion.velocity()));
        value.add("motionAcceleration", vector(motion.acceleration()));
        value.addProperty("motionConfidence", motion.confidence());
        value.addProperty("phase", snapshot.phase());
        value.addProperty("source", body.getActiveSourceType() == null ? null : body.getActiveSourceType().name());
        value.addProperty("direct", snapshot.directMotion());
        value.addProperty("guidanceApplied", flight.guidanceAppliedLastTick());
        return value;
    }

    /** 向量只保存世界三分量，空点与零点严格分开。 */
    private static JsonElement vector(Vec3 vector) {
        if (vector == null) return JsonNull.INSTANCE;
        var values = new JsonArray(); values.add(vector.x); values.add(vector.y); values.add(vector.z); return values;
    }

    /** 固定精度递归比较，错误路径包含入口、刻索引和字段，能直接定位首个差异。 */
    private static void assertJson(JsonElement expected, JsonElement actual, String path) {
        assertNotNull(actual, path);
        if (expected.isJsonObject()) {
            assertTrue(actual.isJsonObject(), path);
            assertEquals(expected.getAsJsonObject().keySet(), actual.getAsJsonObject().keySet(), path);
            expected.getAsJsonObject().entrySet().forEach(entry ->
                    assertJson(entry.getValue(), actual.getAsJsonObject().get(entry.getKey()), path + "." + entry.getKey()));
        } else if (expected.isJsonArray()) {
            assertTrue(actual.isJsonArray(), path);
            assertEquals(expected.getAsJsonArray().size(), actual.getAsJsonArray().size(), path);
            for (int i = 0; i < expected.getAsJsonArray().size(); i++)
                assertJson(expected.getAsJsonArray().get(i), actual.getAsJsonArray().get(i), path + "[" + i + "]");
        } else if (expected.isJsonPrimitive() && expected.getAsJsonPrimitive().isNumber()) {
            assertTrue(actual.isJsonPrimitive() && actual.getAsJsonPrimitive().isNumber(), path);
            assertEquals(expected.getAsDouble(), actual.getAsDouble(), EPSILON, path);
        } else assertEquals(expected, actual, path);
    }
}
