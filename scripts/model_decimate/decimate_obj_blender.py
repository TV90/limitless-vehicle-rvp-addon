#!/usr/bin/env python3
"""在 Blender 内运行的 OBJ 降面器（无头批处理用）。

由 scripts/model_decimate/decimate_models.py 调用，也可手动执行：

    blender.exe -b --python scripts/model_decimate/decimate_obj_blender.py -- \
        "in.obj" "out.obj" --mode vehicle --target 25000 --floor 80 \
        --merge auto --report "report.json"

两种模式：
  vehicle  —— 先逐对象降面（带单对象保底），再合并到目标部件（body/turret/gun/mg/sight/
              wheel_*/susp_*/track_*）；导弹几何按 --missile-prefix 剔除（另由 missiles 模式导出）；
  missiles —— 只保留一枚导弹（按空间聚类选最靠 +X 的一枚），合并为单对象后降面。

命名兼容两套写法：
  vehicle#wheel_l_01_8 / bone_turret_47 / @root_0      （BTR-90 这类带前缀）
  wheel_l_drive_13 / turret_162 / x_root_240           （T-80BVM 这类无前缀）
识别不了的舱盖/外挂件按“顶点落在炮塔包围盒内的比例 ≥ 0.9”自动归炮塔，否则归车体。

降面分两遍：先逐对象按全局比例降（单对象保底 --floor）；车体/炮塔/炮管另有
--structural-min 下限（默认 0.2，仅作用于车身/炮塔/炮管的大块壳体），低于该比例会撕开面板、出现“车体破损”；
总量超标时只对这三类结构件再补一刀，轮子/履带/悬挂不会被二次压缩。

参数说明：
  --target   整车（或单枚导弹）目标三角形总数，默认 30000 / 导弹 1200
  --floor    单个对象最少保留三角形，防止天线、机枪这类小件被降没，默认 80
  --structural-min  车体/炮塔/炮管大件（>=3000 面）的最低保留比例，默认 0.2
  --merge    auto = 按名称 + 空间包围盒合并；none = 保持原对象
  --weld     降面前按距离焊接重合顶点的阈值（米），默认 0.0005；0 = 不焊
  --margin   空间判定时炮塔包围盒的外扩量（米），默认 0.05
  --report   输出 JSON 报告路径（三角形前后对比、部件明细、空间判定明细）

坐标：导入/导出都用 Blender 默认的 OBJ 轴向（Y-up、-Z forward），
原模型是米、Y-up、+Z 纵向，round-trip 后保持原坐标，不要额外加旋转。
"""

import argparse
import json
import math
import os
import re
import sys
import time

import bpy

# 导弹对象名前缀：可配（不同包命名不同）。前缀命中时，
# 带 container / cap 的对象视为发射筒与端盖（留在载具），其余是弹体与尾翼（武器 display）。
MISSILE_PREFIXES = ["9m133_rocket#"]


# ---------------------------------------------------------------------------
# 参数
# ---------------------------------------------------------------------------

def parse_args():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    ap = argparse.ArgumentParser(description="RVP OBJ decimator (runs inside Blender)")
    ap.add_argument("input")
    ap.add_argument("output")
    ap.add_argument("--mode", choices=("vehicle", "missiles"), default="vehicle")
    ap.add_argument("--target", type=int, default=0, help="0 = 按模式取默认值")
    ap.add_argument("--floor", type=int, default=80)
    ap.add_argument("--structural-min", type=float, default=0.2,
                    help="车体/炮塔/炮管大件的最低保留比例，低于它会撕裂面板，默认 0.2")
    ap.add_argument("--merge", choices=("auto", "none"), default="auto")
    ap.add_argument("--weld", type=float, default=0.0005,
                    help="降面前按距离焊接重合顶点（米），默认 0.0005；0 = 不焊")
    ap.add_argument("--margin", type=float, default=0.05, help="炮塔包围盒外扩（米），默认 0.05")
    ap.add_argument("--missile-prefix", default="9m133_rocket#",
                    help="导弹对象名前缀，逗号分隔；用于区分弹体与发射筒")
    ap.add_argument("--report", default="")
    return ap.parse_args(argv)


# ---------------------------------------------------------------------------
# 对象分类（合并到目标部件）
# ---------------------------------------------------------------------------

def classify_name(name: str):
    """按名字给出目标部件；返回 None 表示交给空间判定。

    兼容两套命名（本批 Broken Arrow 资产）：
      vehicle#wheel_l_01_8 / bone_turret_47 / @root_0   （BTR-90 这类带前缀）
      wheel_l_drive_13 / turret_162 / x_root_240        （T-80BVM 这类无前缀）
    """
    low = name.lower()
    short = low.split("#")[-1]          # 去掉 vehicle# 前缀

    # 导弹：发射筒与端盖留在炮塔；弹体 + 尾翼属于武器 display
    for prefix in MISSILE_PREFIXES:
        if name.startswith(prefix):
            if "container" in low or any(low.startswith(p + "cap") for p in MISSILE_PREFIXES):
                return "turret"
            return "missile"

    # 车轮：保留每个轮子独立（去掉名字末尾的序号）
    m = re.match(r"^wheel[_-]?([lr])[_-]?(.+?)(?:_\d+)?$", short)
    if m:
        suffix = re.sub(r"_\d+$", "", m.group(2))
        return f"wheel_{m.group(1)}_{suffix}"

    # 履带：左右各一根骨
    m = re.match(r"^track[_-]?([lr])", short)
    if m:
        return f"track_{m.group(1)}"

    # 悬挂：同一轮的多个子对象合并
    m = re.match(r"^suspension[_-]?([lr])[_-]?(\d+)?", short)
    if m:
        idx = m.group(2) or "00"
        return f"susp_{m.group(1)}_{idx}"

    if "turret" in short:
        return "turret"
    if short.startswith("gun") or "gun_" in short or "barrel" in short:
        return "gun"
    if short.startswith("mg") or "_mg_" in short:
        return "mg"
    if "sight" in short:
        return "sight"
    if short.startswith(("x_root", "body", "hull", "@root")):
        return "body"
    # 舱盖 / 外挂装饰 / 防雷滚轮等：靠空间位置判定归属
    return None


def mesh_center(obj):
    """世界坐标系下的包围盒中心（用于空间判定与导弹聚类）。"""
    coords = [obj.matrix_world @ v.co for v in obj.data.vertices]
    xs = [c.x for c in coords]
    ys = [c.y for c in coords]
    zs = [c.z for c in coords]
    return ((min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2, (min(zs) + max(zs)) / 2)


def mesh_bbox(obj):
    """世界坐标系包围盒 (min, max)。"""
    coords = [obj.matrix_world @ v.co for v in obj.data.vertices]
    mn = (min(c.x for c in coords), min(c.y for c in coords), min(c.z for c in coords))
    mx = (max(c.x for c in coords), max(c.y for c in coords), max(c.z for c in coords))
    return mn, mx


def in_bbox(p, mn, mx, margin):
    return all(mn[i] - margin <= p[i] <= mx[i] + margin for i in range(3))


def inside_ratio(obj, mn, mx, margin):
    """对象顶点落在包围盒内的比例（0~1）。

    只用一个“中心是否在盒内”会误判：车体侧门、首上舱盖的中心也可能落进炮塔盒。
    用顶点占比更稳：炮塔上的舱盖/装饰≈1.0，车体侧门≈0.2，首上舱盖≈0.5。
    """
    total = 0
    inside = 0
    mw = obj.matrix_world
    for v in obj.data.vertices:
        p = mw @ v.co
        total += 1
        if in_bbox((p.x, p.y, p.z), mn, mx, margin):
            inside += 1
    return inside / total if total else 0.0


# ---------------------------------------------------------------------------
# 场景操作
# ---------------------------------------------------------------------------

def clear_scene():
    bpy.ops.wm.read_factory_settings(use_empty=True)


def import_obj(path):
    bpy.ops.wm.obj_import(filepath=path)   # 4.x：对象按 o 拆分，保持原坐标
    return [o for o in bpy.context.scene.objects if o.type == "MESH"]


def tri_count(obj):
    """三角形数：mesh.loop_triangles 需要先 calc_loop_triangles。"""
    me = obj.data
    me.calc_loop_triangles()
    return len(me.loop_triangles)


def select_only(objs, active=None):
    bpy.ops.object.select_all(action="DESELECT")
    for o in objs:
        o.select_set(True)
    bpy.context.view_layer.objects.active = active or (objs[0] if objs else None)


def join_group(objs, new_name):
    """把同部件对象 join 成一个，命名为目标部件名。"""
    if len(objs) == 1:
        objs[0].name = new_name
        objs[0].data.name = new_name
        return objs[0]
    select_only(objs, objs[0])
    bpy.ops.object.join()
    joined = bpy.context.view_layer.objects.active
    joined.name = new_name
    joined.data.name = new_name
    return joined


def weld_object(obj, threshold):
    """按距离焊接顶点；UV 是逐 loop 数据，焊接不会合并 UV 岛。"""
    if threshold <= 0:
        return
    select_only([obj], obj)
    bpy.ops.object.mode_set(mode="EDIT")
    bpy.ops.mesh.select_all(action="SELECT")
    bpy.ops.mesh.remove_doubles(threshold=threshold)
    bpy.ops.object.mode_set(mode="OBJECT")


def decimate(obj, ratio):
    """Collapse 降面，保留 UV（逐 loop 插值）。"""
    ratio = min(max(ratio, 0.0), 1.0)
    if ratio >= 0.999 or len(obj.data.polygons) == 0:
        return
    mod = obj.modifiers.new("RVP_Decimate", "DECIMATE")
    mod.decimate_type = "COLLAPSE"
    mod.ratio = ratio
    mod.use_collapse_triangulate = True
    select_only([obj], obj)
    bpy.ops.object.modifier_apply(modifier=mod.name)


def fix_mtl_paths(obj_path):
    """把 MTL 里的贴图路径改成相对 `textures/<文件名>`。

    Blender 导出的 MTL 会写导入时的绝对路径（甚至 `C:/build/...`），
    换机器/换目录就丢贴图；输出目录已经复制了 textures/，统一改成相对路径即可。
    """
    mtl_path = os.path.splitext(obj_path)[0] + ".mtl"
    if not os.path.isfile(mtl_path):
        return
    out = []
    with open(mtl_path, encoding="utf-8", errors="replace") as f:
        for line in f:
            line = line.rstrip("\n")
            m = re.match(r"^(map_\S+)\s+(.+)$", line)
            if m:
                name = os.path.basename(m.group(2).replace("\\", "/"))
                out.append(f"{m.group(1)} textures/{name}")
            else:
                out.append(line)
    with open(mtl_path, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(out) + "\n")


def export_obj(path):
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    bpy.ops.wm.obj_export(
        filepath=path,
        export_selected_objects=False,
        export_uv=True,
        export_normals=True,
        export_materials=True,
    )
    fix_mtl_paths(path)


# ---------------------------------------------------------------------------
# 两种模式
# ---------------------------------------------------------------------------

def run_vehicle(args, report):
    """整车：分类合并 → 逐部件降面 → 导出。"""
    objs = import_obj(args.input)

    # 1) 名字分类；未命中的留给空间判定
    part_of = {}
    ambiguous = []
    for o in objs:
        part = classify_name(o.name)
        if part is None:
            ambiguous.append(o)
        else:
            part_of[o.name] = part

    # 2) 炮塔包围盒：由已确定的炮塔对象（含发射筒）决定
    turret_objs = [o for o in objs if part_of.get(o.name) == "turret"]
    if turret_objs:
        tmn = [min(mesh_bbox(o)[0][i] for o in turret_objs) for i in range(3)]
        tmx = [max(mesh_bbox(o)[1][i] for o in turret_objs) for i in range(3)]
    else:
        tmn, tmx = (0, 0, 0), (0, 0, 0)

    # 3) 空间判定：顶点有 90% 以上落在炮塔包围盒内 → turret，否则 body
    for o in ambiguous:
        ratio = inside_ratio(o, tmn, tmx, args.margin) if turret_objs else 0.0
        part_of[o.name] = "turret" if ratio >= 0.9 else "body"
        report.setdefault("ambiguous", []).append({"name": o.name, "turret_ratio": round(ratio, 3)})
    report["turret_bbox"] = [[round(v, 3) for v in tmn], [round(v, 3) for v in tmx]]

    # 4) 导弹剔除（另由 missiles 模式导出）
    missiles = [o for o in objs if part_of.get(o.name) == "missile"]
    report["missiles"] = {
        "objects": [o.name for o in missiles],
        "tris": sum(tri_count(o) for o in missiles),
    }
    objs = [o for o in objs if part_of.get(o.name) != "missile"]
    for o in missiles:
        part_of.pop(o.name, None)
        bpy.data.objects.remove(o, do_unlink=True)

    # 5) 降面前先按距离焊接：本批 OBJ 的顶点在 UV/材质缝处大量重复
    #    （@root 64k 三角形里有 9 万条边界边），不焊直接 Collapse 会沿缝撕开，
    #    表现为车体破洞。焊 0.5 mm 只合并真正重合的点，UV 仍按 loop 保留。
    if args.weld > 0:
        for o in objs:
            weld_object(o, args.weld)

    # 5.1) 先逐对象降面：全局比例 + 单对象保底。
    #    必须在 join 之前做——join 之后 floor 只作用于整块部件，
    #    天线这类 100 面的小件会被大比例直接抹掉。
    orig_total = sum(tri_count(o) for o in objs)
    target = args.target or 30000
    ratio = target / orig_total if orig_total else 1.0
    report["ratio"] = ratio
    structural = ("body", "turret", "gun")
    for o in objs:
        n = tri_count(o)
        if n <= args.floor:
            continue
        r = max(ratio, args.floor / n)
        # 车体/炮塔/炮管的大块壳体有大量开放面板边：压到 20% 以下会撕开面板、出现“破损”。
        # 只保护大件（>=3000 面），舱盖/装饰这类小件仍按全局比例降。
        if part_of.get(o.name) in structural and n >= 3000:
            r = max(r, args.structural_min)
        decimate(o, r)

    # 5.2) 不再做“二次补偿”：同一网格连续两次 Collapse 会把薄面板拉成尖刺
    #      （实测 body 包围盒从 8.13 m 涨到 11.27 m）。总量以单次降面结果为准。

    # 6) 合并到目标部件（先记成员名——join 会删掉被合并对象）
    groups = {}
    for o in objs:
        groups.setdefault(part_of[o.name], []).append(o)
    member_names = {part: [o.name for o in group] for part, group in groups.items()}
    parts = []
    for part, group in sorted(groups.items()):
        if args.merge == "auto" and len(group) > 1:
            obj = join_group(group, part)
        else:
            obj = group[0]
            obj.name = part
        weld_object(obj, args.weld)
        parts.append(obj)

    # 7) 报告 + 导出
    report["parts"] = []
    for obj in parts:
        n = tri_count(obj)
        report["parts"].append({
            "name": obj.name,
            "objects": len(member_names[obj.name]),
            "members": member_names[obj.name],
            "tris": n,
        })
    report["orig_tris"] = orig_total
    report["dec_tris"] = sum(p["tris"] for p in report["parts"])
    export_obj(args.output)


def is_missile_name(name: str) -> bool:
    """名字是否属于导弹（任一枚的前缀命中）。"""
    return any(name.startswith(p) for p in MISSILE_PREFIXES)


def run_missiles(args, report):
    """导弹：只留一枚（按 +X 方向最小正 X 聚类）→ 合并 → 降面 → 导出。"""
    objs = import_obj(args.input)
    cand = [o for o in objs if is_missile_name(o.name)
            and "container" not in o.name.lower()
            and not any(o.name.lower().startswith(p + "cap") for p in MISSILE_PREFIXES)]
    if not cand:
        report["error"] = "没有找到导弹对象"
        return

    # 先按三角形数找“弹体”（最大的一批），再把尾翼/端盖等分配给最近的弹体，
    # 取“最小正 X”的那一枚。相邻发射筒只差 0.17 m，不能按 X 取整聚类。
    counts = {o.name: tri_count(o) for o in cand}
    max_t = max(counts.values())
    bodies = [o for o in cand if counts[o.name] >= max_t * 0.5]
    if bodies:
        centers = {o.name: mesh_center(o) for o in bodies}
        positive = [o for o in bodies if centers[o.name][0] > 0]
        anchor = min(positive, key=lambda o: centers[o.name][0]) if positive else \
            min(bodies, key=lambda o: abs(centers[o.name][0]))
        keep = []
        for o in cand:
            c = mesh_center(o)
            nearest = min(bodies, key=lambda b: sum((c[i] - centers[b.name][i]) ** 2 for i in range(3)))
            if nearest is anchor:
                keep.append(o)
    else:
        # 兜底：整组只留最靠 +X 的一簇
        clusters = {}
        for o in cand:
            clusters.setdefault(round(mesh_center(o)[0], 1), []).append(o)
        positive = sorted([x for x in clusters if x > 0])
        keep = clusters[positive[0] if positive else sorted(clusters)[0]]

    # 只保留这一枚导弹（弹体 + 尾翼），其余整车对象全部删掉，否则会连带导出整台车
    keep_names = {o.name for o in keep}
    for o in [x for x in bpy.context.scene.objects if x.type == "MESH"]:
        if o.name not in keep_names:
            bpy.data.objects.remove(o, do_unlink=True)

    obj = join_group(keep, "missile")
    obj.name = "missile"
    weld_object(obj, args.weld)

    orig = tri_count(obj)
    target = args.target or 1200
    report["orig_tris"] = orig
    decimate(obj, target / orig if orig else 1.0)
    report["dec_tris"] = tri_count(obj)
    report["parts"] = [{"name": "missile", "objects": len(keep), "tris": report["dec_tris"]}]
    export_obj(args.output)


# ---------------------------------------------------------------------------
# 入口
# ---------------------------------------------------------------------------

def main():
    global MISSILE_PREFIXES

    args = parse_args()
    MISSILE_PREFIXES = [p.strip() for p in args.missile_prefix.split(",") if p.strip()]
    t0 = time.time()
    clear_scene()

    report = {
        "input": os.path.abspath(args.input),
        "output": os.path.abspath(args.output),
        "mode": args.mode,
        "target": args.target,
        "floor": args.floor,
        "merge": args.merge,
    }

    if args.mode == "vehicle":
        run_vehicle(args, report)
    else:
        run_missiles(args, report)

    report["seconds"] = round(time.time() - t0, 1)

    if args.report:
        os.makedirs(os.path.dirname(os.path.abspath(args.report)), exist_ok=True)
        with open(args.report, "w", encoding="utf-8") as f:
            json.dump(report, f, ensure_ascii=False, indent=2)

    print("[RVP-decimate] %s %s -> %s tris (%.1fs)" % (
        args.mode,
        report.get("orig_tris", 0),
        report.get("dec_tris", 0),
        report["seconds"],
    ))


if __name__ == "__main__":
    main()
