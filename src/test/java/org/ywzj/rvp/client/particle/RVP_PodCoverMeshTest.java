package org.ywzj.rvp.client.particle;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 用真实端盖几何检查裁切和配置映射，不启动游戏。 */
class RVP_PodCoverMeshTest {
    private static JsonObject read(String ns, String relative) throws IOException {
        // 赞助包目录带版本号，资源命名空间不带版本号。
        String directory = ns.equals("rvp_sponsor") ? "rvp_sponsor-1.0.1" : ns;
        Path root = Path.of("limitless_vehicle", directory, "assets", ns);
        return JsonParser.parseString(Files.readString(root.resolve(relative + ".json"))).getAsJsonObject();
    }

    private static JsonObject geometry(String ns, String id) throws IOException {
        return read(ns, "models/bedrock/entity/" + id).getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
    }

    // 跨车型样本仅在内存里启用。无需给该车的正式显示配置增加破盖效果。
    private static JsonObject secondDisplay() throws IOException {
        var display = read("rvp_eu", "display/vehicle/9p157");
        display.add("launch_cover_effects", JsonParser.parseString("""
                [{"part_unit":"turret","bolt_indices":[0,1],"shape":"circle",
                  "cover_bones":["tube_cap_01","tube_cap_02"]}]
                """));
        return display;
    }

    private static float area(List<RVP_PodCoverMesh.Piece> pieces) {
        float area = 0;
        for (var piece : pieces) {
            var v = piece.vertices();
            assertEquals(0, v.size()%3);
            for (var point : v) {
                assertTrue(point.u() >= 0 && point.u() <= 1 && point.v() >= 0 && point.v() <= 1);
            }
            for (int i = 0; i < v.size(); i += 3) {
                var a=v.get(i); var b=v.get(i+1); var c=v.get(i+2);
                area += ((b.x()-a.x())*(c.y()-a.y())-(b.y()-a.y())*(c.x()-a.x()))*.5f;
            }
        }
        return area;
    }

    @Test void circleAndRectangleKeepFrontOnly() throws Exception {
        var d = RVP_PodCoverLibrary.bake(read("rvp_sponsor", "display/vehicle/phl191"), geometry("rvp_sponsor","phl191"));
        var map = d.stations().get("launcher");
        assertEquals(10, map.size());
        for (int i = 0; i < 10; i++) {
            var mesh = map.get(i);
            String side = i % 2 == 0 ? "l" : "r";
            String name = i < 8 ? "p25_pod_cover_" + side + (i / 2 + 1) : "pod_cover_" + side;
            assertEquals(name, mesh.bone());
            assertEquals(3, mesh.layouts().size());
            for (var pieces : mesh.layouts()) {
                assertEquals(i < 8 ? 5 : 7, pieces.size());
                assertEquals(i < 8 ? .193f : 1.703f, area(pieces), .006f);
            }
        }
    }

    @Test void independentSecondDisplay() throws Exception {
        var d = RVP_PodCoverLibrary.bake(secondDisplay(), geometry("rvp_eu","9p157"));
        var map = d.stations().get("turret");
        assertEquals(2, map.size());
        for (var mesh : map.values()) for (var layout : mesh.layouts()) {
            assertEquals(4, layout.size());
            assertEquals(.02836f, area(layout), .001f);
        }
    }

    @Test void matchingSeedAndModelGiveIdenticalLayouts() throws Exception {
        var root = secondDisplay();
        var geo = geometry("rvp_eu","9p157");
        var first = RVP_PodCoverLibrary.bake(root,geo);
        assertEquals(first, RVP_PodCoverLibrary.bake(root,geo));
        var layouts = first.stations().get("turret").get(0).layouts();
        assertNotEquals(layouts.get(0),layouts.get(1));
    }

    @Test void rejectMismatchedBonesAndDuplicatePorts() throws Exception {
        var root = secondDisplay();
        var geo = geometry("rvp_eu","9p157");
        var effects = root.getAsJsonArray("launch_cover_effects");
        effects.add(effects.get(0));
        assertThrows(IllegalArgumentException.class, () -> RVP_PodCoverLibrary.bake(root,geo));
        effects.remove(1);
        var rule = effects.get(0).getAsJsonObject();
        rule.getAsJsonArray("cover_bones").remove(0);
        assertThrows(IllegalArgumentException.class, () -> RVP_PodCoverLibrary.bake(root,geo));
        rule.getAsJsonArray("cover_bones").add("missing_bone");
        assertThrows(IllegalArgumentException.class, () -> RVP_PodCoverLibrary.bake(root,geo));
    }
}
