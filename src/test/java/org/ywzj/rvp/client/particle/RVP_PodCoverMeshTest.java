package org.ywzj.rvp.client.particle;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 用已知投影面积的双面端盖检查裁切和配置映射，不依赖任何载具包。 */
class RVP_PodCoverMeshTest {
    private static JsonObject display() {
        return JsonParser.parseString("""
                {"texture":"sample:cover","launch_cover_effects":[
                  {"part_unit":"launcher","bolt_indices":[0,2],"shape":"circle","front_axis":"-z",
                   "cover_bones":["left","right"]},
                  {"part_unit":"launcher","bolt_indices":[1],"shape":"rectangle","cover_bones":["wide"]}]}
                """).getAsJsonObject();
    }

    private static JsonObject geometry() {
        // 正面是 2×1 格长方形，背面是两条对角线均为 1 格的菱形。两面的顶点绕序相反。
        var mesh = JsonParser.parseString("""
                {"positions":[[16,-8,8],[-16,-8,8],[-16,8,8],[16,8,8],
                              [0,-8,-8],[8,0,-8],[0,8,-8],[-8,0,-8]],
                 "uvs":[[0,0],[16,0],[16,16],[0,16]],
                 "polys":[[[0,0,0],[1,0,1],[2,0,2],[3,0,3]],
                          [[4,0,0],[5,0,1],[6,0,2],[7,0,3]]]}
                """);
        var geometry = JsonParser.parseString("""
                {"description":{"texture_width":16,"texture_height":16},"bones":[]}
                """).getAsJsonObject();
        for (String name : List.of("left", "right", "wide")) {
            var bone = new JsonObject();
            bone.addProperty("name", name);
            bone.add("poly_mesh", mesh);
            geometry.getAsJsonArray("bones").add(bone);
        }
        return geometry;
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

    @Test void circleAndRectangleKeepFrontOnly() {
        var map = RVP_PodCoverLibrary.bake(display(), geometry()).stations().get("launcher");
        assertEquals(3, map.size());
        var names = List.of("left", "wide", "right");
        for (int i = 0; i < names.size(); i++) {
            var mesh = map.get(i);
            assertEquals(names.get(i), mesh.bone());
            assertEquals(3, mesh.layouts().size());
            for (var pieces : mesh.layouts()) {
                assertEquals(i == 1 ? 7 : 6, pieces.size());
                assertEquals(i == 1 ? 2f : .5f, area(pieces), 1e-5f);
            }
        }
    }

    @Test void independentStationsCanSharePortNumbers() {
        var root = display();
        var effects = root.getAsJsonArray("launch_cover_effects");
        var separate = effects.get(1).getAsJsonObject();
        separate.addProperty("part_unit", "other");
        separate.add("bolt_indices", JsonParser.parseString("[0]"));
        var stations = RVP_PodCoverLibrary.bake(root, geometry()).stations();
        assertEquals("left", stations.get("launcher").get(0).bone());
        assertEquals("wide", stations.get("other").get(0).bone());
    }

    @Test void matchingSeedAndModelGiveIdenticalLayouts() {
        var root = display();
        var geo = geometry();
        var first = RVP_PodCoverLibrary.bake(root,geo);
        assertEquals(first, RVP_PodCoverLibrary.bake(root,geo));
        var layouts = first.stations().get("launcher").get(0).layouts();
        assertNotEquals(layouts.get(0),layouts.get(1));
    }

    @Test void rejectMismatchedBonesAndDuplicatePorts() {
        var root = display();
        var geo = geometry();
        var effects = root.getAsJsonArray("launch_cover_effects");
        effects.add(effects.get(0));
        assertThrows(IllegalArgumentException.class, () -> RVP_PodCoverLibrary.bake(root,geo));
        effects.remove(2);
        var rule = effects.get(0).getAsJsonObject();
        rule.getAsJsonArray("cover_bones").remove(0);
        assertThrows(IllegalArgumentException.class, () -> RVP_PodCoverLibrary.bake(root,geo));
        rule.getAsJsonArray("cover_bones").add("missing_bone");
        assertThrows(IllegalArgumentException.class, () -> RVP_PodCoverLibrary.bake(root,geo));
    }
}
