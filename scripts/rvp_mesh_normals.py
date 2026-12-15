"""按 Meshy 的导出约定检查 Bedrock 显示模型。只在指定的独立输出目录生成修复副本。"""
import argparse
from collections import defaultdict
import json
from pathlib import Path
import re

import numpy as np


# 与修复版 Meshy 的默认 60° 平滑角、四位小数法线键一致。
SMOOTH_COS = 0.5
# 同一表面跨分件时，先找近乎共面的配对，再在这些外表面之间平滑。
PAIR_COS = 0.995
EPS = 1e-7


def unit(v):
    """逐行归一化，保留零向量供退化面检测。"""
    return v / np.maximum(np.linalg.norm(v, axis=-1, keepdims=True), 1e-15)


def key(v):
    return tuple(np.floor(v * 10000 + .5).astype(int))


class Mesh:
    """索引为 [位置, 法线, UV]。同坐标的独立顶点仍按各自索引保留硬边。"""

    def __init__(self, data):
        self.data = data
        self.indices = np.asarray(data["polys"], dtype=int)
        self.positions = np.asarray(data["positions"], dtype=float)
        self.normals = np.asarray(data["normals"], dtype=float)
        if self.indices.ndim != 3 or self.indices.shape[1] not in (3, 4) or self.indices.shape[2] != 3:
            raise ValueError("需要索引式三角面或四边面")
        for col, field in enumerate(("positions", "normals", "uvs")):
            ids = self.indices[:, :, col]
            if ids.min() < 0 or ids.max() >= len(data[field]):
                raise ValueError(f"{field} 索引越界")
        if not np.isfinite(self.positions).all() or not np.isfinite(self.normals).all():
            raise ValueError("存在非有限坐标或法线")
        self.ids = self.indices[:, :, 0]
        p = self.positions[self.ids]
        # 文件坐标已包含 Mesh 旋转和 X 反射。通过反向叉积抵消反射的手性变化。
        cross = np.cross(p[:, 2] - p[:, 0], p[:, 1] - p[:, 0])
        self.valid = np.linalg.norm(cross, axis=1) > EPS
        self.face = unit(cross)
        self.old = self.normals[self.indices[:, :, 1]]
        dot = (self.face[:, None] * self.old).sum(axis=2)
        # 为导出舍入保留千分之一容差。合格的手工法线不重算。
        self.bad = self.valid & ((dot.min(axis=1) < SMOOTH_COS - .001) |
                                 (abs(np.linalg.norm(self.old, axis=2) - 1).max(axis=1) > .001))
        self.inverted = self.valid & (dot.min(axis=1) < 0)
        self.changes = {}

    def smooth(self, rebuild=False):
        """同一顶点的相邻面等权平均。重复的第四角仅记一次。"""
        # 整片法线坐标系错误时，同一网格内小于阈值的旋转误差也一并重算。
        full = rebuild or self.inverted.sum() > .25 * len(self.ids)
        selected = self.valid if full else self.bad
        if not selected.any():
            return
        adjacent = defaultdict(list)
        for i in np.flatnonzero(self.valid):
            for vertex in set(self.ids[i]):
                adjacent[vertex].append(i)
        for i in np.flatnonzero(selected):
            for vertex in set(self.ids[i]):
                near = self.face[adjacent[vertex]]
                keep = near @ self.face[i] >= SMOOTH_COS - 1e-10
                self.changes[i, vertex] = unit(near[keep].sum(axis=0))

    def write(self):
        """按面角分配法线索引，不原地翻转相邻面共用的向量。"""
        if not self.changes:
            return 0
        lookup = {key(v): i for i, v in enumerate(self.normals)}
        count = 0
        for (i, vertex), direction in sorted(self.changes.items()):
            for j in np.flatnonzero(self.ids[i] == vertex):
                if key(self.old[i, j]) == key(direction):
                    continue
                nk = key(direction)
                if nk not in lookup:
                    lookup[nk] = len(self.data["normals"])
                    self.data["normals"].append(direction.round(8).tolist())
                self.data["polys"][i][j][1] = lookup[nk]
                count += 1
        return count


def stitch(left, right):
    """同一物体拆成两骨后，只平滑共享位置的连续面，断面和内壁不参与。"""
    def corners(mesh):
        result = defaultdict(list)
        for i in np.flatnonzero(mesh.valid):
            for vertex in set(mesh.ids[i]):
                result[tuple(mesh.positions[vertex])].append((i, vertex))
        return result

    a, b = corners(left), corners(right)
    pairs = 0
    for xyz in sorted(a.keys() & b.keys()):
        # 两侧都存在近似同向的面才算连续，单侧的切面不会入选。
        matches = [(i, j) for i in a[xyz] for j in b[xyz]
                   if left.face[i[0]] @ right.face[j[0]] >= PAIR_COS]
        if not matches:
            continue
        pairs += 1
        joined = [(m, corner) for side, m in enumerate((left, right))
                  for corner in sorted({pair[side] for pair in matches})]
        near = np.array([m.face[i] for m, (i, _) in joined])
        for m, corner in joined:
            candidates = near[near @ m.face[corner[0]] >= SMOOTH_COS - 1e-10]
            m.changes[corner] = unit(candidates.sum(axis=0))
    return pairs


def process(doc, rebuild=False):
    result = dict(meshes=0, inverted=0, suspect=0, degenerate=0, shared=0, changed=0)
    for geo in doc["minecraft:geometry"]:
        meshes = {}
        for bone in geo["bones"]:
            data = bone.get("poly_mesh")
            if not data or not data.get("polys"):
                continue
            m = Mesh(data)
            meshes[bone["name"]] = m
            result["meshes"] += 1
            result["inverted"] += int(m.inverted.sum())
            result["suspect"] += int(m.bad.sum())
            result["degenerate"] += int((~m.valid).sum())
            m.smooth(rebuild)
        for name, m in meshes.items():
            if name.endswith("_hurt") and name[:-5] in meshes:
                result["shared"] += stitch(meshes[name[:-5]], m)
        for m in meshes.values():
            result["changed"] += m.write()
    return result


def encode(raw, doc):
    """仅替换 normals 的新增项与 polys 中的法线索引，保留原文换行和浮点精度。"""
    text = raw.decode("utf-8")
    decoder = json.JSONDecoder()
    patches = []
    start = 0
    for geo in doc["minecraft:geometry"]:
        for bone in geo["bones"]:
            data = bone.get("poly_mesh")
            if not data:
                continue
            start = text.index('"poly_mesh"', start) + len('"poly_mesh"')
            for field in ("normals", "polys"):
                pos = text.index("[", text.index('"' + field + '"', start))
                before, end = decoder.raw_decode(text, pos)
                after = data[field]
                if before == after:
                    continue
                if field == "normals":
                    if not before or after[:len(before)] != before:
                        raise ValueError("原法线数组被更改")
                    last = text.rindex("]", pos, end-1) + 1
                    sep = "," + re.match(r"\s*", text[pos+1:]).group()
                    extra = "".join(sep + json.dumps(v, separators=(",", ":"))
                                    for v in after[len(before):])
                    patches.append((last, last, extra))
                else:
                    nums = re.finditer(r"\d+", text[pos:end])
                    for number, value in zip(nums, np.asarray(after).flat, strict=True):
                        if int(number.group()) != value:
                            patches.append((pos+number.start(), pos+number.end(), str(value)))
    pieces = []
    last = 0
    for i, j, value in sorted(patches):
        pieces.extend((text[last:i], value))
        last = j
    pieces.append(text[last:])
    output = "".join(pieces).encode("utf-8")
    if json.loads(output) != doc:
        raise ValueError("输出回读不一致")
    return output


def repair(raw, rebuild=False):
    doc = json.loads(raw)
    result = process(doc, rebuild)
    if not result["changed"]:
        return raw, result
    output = encode(raw, doc)
    check = process(json.loads(output), rebuild)
    if check["changed"] or check["suspect"]:
        raise ValueError(f"重复检查未通过 {check}")
    return output, result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("models", nargs="+", type=Path, help="显示模型 JSON 文件")
    parser.add_argument("--out", type=Path, help="仅输出变化的文件，省略时只检查")
    parser.add_argument("--root", type=Path, default=Path.cwd(), help="输出的相对路径基准")
    parser.add_argument("--rebuild", action="store_true", help="重算所有有效面，覆盖手工法线")
    args = parser.parse_args()
    changed = False
    for path in args.models:
        output, report = repair(path.read_bytes(), args.rebuild)
        print(path, json.dumps(report))
        if report["changed"]:
            changed = True
            if args.out:
                dest = args.out.resolve() / path.resolve().relative_to(args.root.resolve())
                if not dest.resolve().is_relative_to(args.out.resolve()) or dest.resolve() == path.resolve():
                    raise ValueError("输出目录必须独立于源文件")
                dest.parent.mkdir(parents=True, exist_ok=True)
                with dest.open("xb") as stream:
                    stream.write(output)
    if changed and not args.out:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
