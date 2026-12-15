"""使用小型网格验证镜像坐标系、共享法线、分件和原文回写。"""
import json
import unittest
import numpy as np

from rvp_mesh_normals import Mesh, repair


def plane(name, normal):
    """导出后的 X 已镜像，所以这块面在游戏中朝 +Z。"""
    return {"name": name, "poly_mesh": {
        "positions": [[0, 0, 0], [-1, 0, 0], [0, 1, 0]],
        "uvs": [[0, 0], [1, 0], [0, 1]],
        "normals": [normal],
        "polys": [[[0, 0, 0], [1, 0, 1], [2, 0, 2], [0, 0, 0]]],
    }}


def encode(*bones):
    return json.dumps({"minecraft:geometry": [{"bones": bones}]}, indent=2).encode() + b"\r\n"


def meshes(raw):
    return [Mesh(b["poly_mesh"]) for b in json.loads(raw)["minecraft:geometry"][0]["bones"]]


class TestNormals(unittest.TestCase):
    def test_unchanged_artist_normal(self):
        src = encode(plane("sheet", [0.6, 0, 0.8]))
        self.assertEqual(repair(src)[0], src)

    def test_shared_index_stays_local(self):
        sheet = plane("sheet", [0, 0, -1])
        m = sheet["poly_mesh"]
        m["polys"].append([m["polys"][0][i] for i in (0, 2, 1, 0)])
        src = encode(sheet)
        out, result = repair(src)
        self.assertEqual(result["inverted"], 1)
        self.assertTrue(out.endswith(b"\r\n"))
        mesh, = meshes(out)
        np.testing.assert_allclose(mesh.old[:, 0], [[0, 0, 1], [0, 0, -1]])
        self.assertEqual(repair(out)[0], out)

    def test_split_surface_keeps_cut_hard(self):
        a = plane("panel", [0.6, 0, 0.8])
        b = plane("panel_hurt", [0, 0, 1])
        b["poly_mesh"]["positions"][1] = [1, 0, 0]
        b["poly_mesh"]["polys"][0].reverse()
        m = a["poly_mesh"]
        m["positions"].append([0, 0, 1])
        m["normals"].append([-1, 0, 0])
        m["polys"].append([[0, 1, 0], [2, 1, 1], [3, 1, 2], [0, 1, 0]])
        out, result = repair(encode(a, b))
        x, y = meshes(out)
        self.assertEqual(result["shared"], 2)
        np.testing.assert_allclose(x.old[0, 0], y.old[0, 0])
        np.testing.assert_allclose(x.old[1, 0], [-1, 0, 0])
        np.testing.assert_allclose(x.old[0, 1], [.6, 0, .8])

    def test_report_degenerate(self):
        obj = plane("sheet", [0, 0, -1])
        obj["poly_mesh"]["positions"][1] = [0, 0, 0]
        raw = encode(obj)
        out, result = repair(raw)
        self.assertEqual(result["degenerate"], 1)
        self.assertEqual(out, raw)

    def test_bad_index_rejected(self):
        obj = plane("sheet", [0, 0, 1])
        obj["poly_mesh"]["polys"][0][0][1] = -1
        with self.assertRaises(ValueError):
            repair(encode(obj))


if __name__ == "__main__":
    unittest.main()
