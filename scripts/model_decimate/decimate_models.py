#!/usr/bin/env python3
"""批量把 RVP-model 里的 OBJ 模型降面（宿主侧调度器）。

它负责：
  1. 找到每个模型包里的嵌套 source/*.zip（Broken Arrow 是双层 zip）并递归解压到
     build/model_src/<包名>/；
  2. 调用 Blender 无头执行 scripts/model_decimate/decimate_obj_blender.py：
       - vehicle 模式：逐对象降面 + 合并部件（剔除导弹弹体）；
       - missiles 模式：单独导出 1 枚导弹，做武器 display 用；
  3. 把贴图统一复制到输出目录的 textures/（兼容 textures/ 子目录与散图两种布局）；
  4. 汇总每台车的原始/成品三角形，打印表格并写 summary.json。

用法（在仓库根目录）：
    python scripts/model_decimate/decimate_models.py --list                     # 列出所有模型包
    python scripts/model_decimate/decimate_models.py --pack btr-90m-russia      # 只做一台
    python scripts/model_decimate/decimate_models.py --all                      # 全部批量
    python scripts/model_decimate/decimate_models.py --pack btr-90m-russia --target 20000 --force

输出（默认）：
    build/model_src/<包名>/...           解压出的原始资产
    build/model_dec/<包名>/<名字>_dec.obj         整车（已合并部件）
    build/model_dec/<包名>/<名字>_dec.mtl/.json
    build/model_dec/<包名>/<名字>_missile.obj     单枚导弹（如包内有）
    build/model_dec/summary.json                  全部结果汇总
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import time
import zipfile

# 默认路径（可用参数覆盖）
DEFAULT_MODELS_ROOT = r"D:\WgameProject\RVP-model"
DEFAULT_BLENDER = r"D:\WorkTools\Blender\Blender 4.26LTS\blender.exe"
DEFAULT_SRC = os.path.join("build", "model_src")
DEFAULT_OUT = os.path.join("build", "model_dec")


# ---------------------------------------------------------------------------
# 工具
# ---------------------------------------------------------------------------

def find_blender(explicit: str) -> str:
    """定位 blender.exe：优先显式参数，其次 PATH。"""
    if explicit and os.path.isfile(explicit):
        return explicit
    on_path = shutil.which("blender")
    if on_path:
        return on_path
    raise SystemExit(f"找不到 Blender：{explicit}（用 --blender 指定 blender.exe）")


def list_packs(models_root: str) -> list[str]:
    """列出 RVP-model 下包含 source/*.zip 或本身就是模型目录的包名（去重）。"""
    if not os.path.isdir(models_root):
        raise SystemExit(f"模型根目录不存在：{models_root}")
    packs = set()
    for name in os.listdir(models_root):
        path = os.path.join(models_root, name)
        if os.path.isdir(path) and os.path.isdir(os.path.join(path, "source")):
            if any(f.endswith(".zip") for f in os.listdir(os.path.join(path, "source"))):
                packs.add(name)
        elif os.path.isfile(path) and name.endswith(".zip"):
            packs.add(name[:-4])
    return sorted(packs)


def resolve_pack(models_root: str, pack: str) -> tuple[str, str | None]:
    """返回 (包目录, 源 zip 路径)。包目录可不存在（只有顶层 zip 时临时解压）。"""
    pack_dir = os.path.join(models_root, pack)
    if os.path.isdir(os.path.join(pack_dir, "source")):
        zips = [os.path.join(pack_dir, "source", f) for f in sorted(os.listdir(os.path.join(pack_dir, "source")))
                if f.endswith(".zip")]
        if zips:
            return pack_dir, zips[0]
    if os.path.isdir(pack_dir):
        return pack_dir, None
    top_zip = os.path.join(models_root, pack + ".zip")
    if os.path.isfile(top_zip):
        return pack_dir, top_zip
    raise SystemExit(f"找不到模型包：{pack}")


def extract_source(zip_path: str, dest: str, force: bool, depth: int = 0) -> None:
    """解压模型 zip；Broken Arrow 的包是双层 zip（source/xxx.zip 里才是 obj），递归解压。"""
    marker = os.path.join(dest, ".extracted")
    if os.path.isfile(marker) and not force:
        return
    if force and depth == 0 and os.path.isdir(dest):
        shutil.rmtree(dest)
    os.makedirs(dest, exist_ok=True)
    with zipfile.ZipFile(zip_path) as z:
        z.extractall(dest)
    with open(marker, "w", encoding="utf-8") as f:
        f.write(os.path.basename(zip_path))
    print(f"  extracted {zip_path} -> {dest}")

    if depth >= 3:
        return
    for root, _dirs, files in os.walk(dest):
        for name in files:
            if name.lower().endswith(".zip"):
                inner = os.path.join(root, name)
                sub = os.path.join(root, os.path.splitext(name)[0])
                extract_source(inner, sub, force, depth + 1)


def find_obj(root: str) -> list[str]:
    """递归找 .obj（跳过输出目录与备份）。"""
    result = []
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in ("__MACOSX", "_dec")]
        for name in filenames:
            if name.lower().endswith(".obj"):
                result.append(os.path.join(dirpath, name))
    return sorted(result)


IMG_EXT = {".png", ".jpg", ".jpeg", ".tga", ".dds", ".bmp"}


def copy_textures(obj_path: str, out_dir: str) -> None:
    """把贴图统一复制到输出目录的 textures/ 下。

    两种来源都支持：
      - obj 同级的 textures/ 目录（BTR-90 这类）；
      - obj 同级的散图（T-80BVM 这类，贴图与 obj 平铺）。
    MTL 统一写 `textures/<文件名>`，所以这里必须落到 textures/。
    """
    obj_dir = os.path.dirname(obj_path)
    dst = os.path.join(out_dir, "textures")
    os.makedirs(dst, exist_ok=True)
    src = os.path.join(obj_dir, "textures")
    if os.path.isdir(src):
        shutil.copytree(src, dst, dirs_exist_ok=True)
    for name in os.listdir(obj_dir):
        if os.path.splitext(name)[1].lower() in IMG_EXT:
            shutil.copy2(os.path.join(obj_dir, name), os.path.join(dst, name))


def run_blender(blender: str, script: str, args: list[str], log_path: str) -> tuple[int, str]:
    """调用 blender -b --factory-startup --python script -- args...；stdout/stderr 落日志。"""
    cmd = [blender, "-b", "--factory-startup", "--python", script, "--"] + args
    proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    with open(log_path, "w", encoding="utf-8") as f:
        f.write(" ".join(cmd) + "\n\n")
        f.write(proc.stdout or "")
        f.write("\n--- stderr ---\n")
        f.write(proc.stderr or "")
    return proc.returncode, (proc.stdout or "") + "\n" + (proc.stderr or "")


# ---------------------------------------------------------------------------
# 单包处理
# ---------------------------------------------------------------------------

def process_pack(blender: str, script: str, models_root: str, pack: str,
                 src_root: str, out_root: str, args, summary: list) -> bool:
    """处理一个模型包：解压 → 整车降面 → 导弹导出 → 复制贴图 → 记录结果。"""
    t0 = time.time()
    pack_dir, zip_path = resolve_pack(models_root, pack)
    src_dir = os.path.join(src_root, pack)
    out_dir = os.path.join(out_root, pack)
    os.makedirs(out_dir, exist_ok=True)

    if zip_path:
        extract_source(zip_path, src_dir, args.force)
    else:
        src_dir = pack_dir   # 包本身就是解压后的目录

    objs = find_obj(src_dir)
    if not objs:
        print(f"[{pack}] 没有找到 .obj")
        return False
    if len(objs) > 1:
        print(f"[{pack}] 找到 {len(objs)} 个 obj，逐个处理")

    ok = True
    for obj in objs:
        stem = os.path.splitext(os.path.basename(obj))[0]
        out_obj = os.path.join(out_dir, stem + "_dec.obj")
        if os.path.isfile(out_obj) and not args.force:
            print(f"[{pack}] 已存在，跳过：{out_obj}（--force 重跑）")
            continue

        # 整车
        report_path = os.path.join(out_dir, stem + "_dec_report.json")
        vehicle_args = [
            obj, out_obj,
            "--mode", "vehicle",
            "--target", str(args.target),
            "--floor", str(args.floor),
            "--structural-min", str(args.structural_min),
            "--merge", args.merge,
            "--weld", str(args.weld),
            "--margin", str(args.margin),
            "--missile-prefix", args.missile_prefix,
            "--report", report_path,
        ]
        if args.dry_run:
            print("  DRY:", " ".join([blender, "-b", "--python", script, "--"] + vehicle_args))
            continue
        code, output = run_blender(blender, script, vehicle_args,
                                   os.path.join(out_dir, stem + "_dec.log"))
        if code != 0 or not os.path.isfile(out_obj):
            print(f"[{pack}] 整车降面失败（exit {code}），见日志")
            print("\n".join(output.strip().splitlines()[-8:]))
            ok = False
            continue
        copy_textures(obj, out_dir)
        with open(report_path, encoding="utf-8") as f:
            rep = json.load(f)

        # 导弹：整车报告确认存在被剔除的导弹对象时才导出
        missile_info = None
        if rep.get("missiles", {}).get("objects"):
            m_out = os.path.join(out_dir, stem + "_missile.obj")
            m_rep = os.path.join(out_dir, stem + "_missile_report.json")
            m_args = [
                obj, m_out,
                "--mode", "missiles",
                "--target", str(args.missile_target),
                "--floor", "40",
                "--weld", str(args.weld),
                "--report", m_rep,
            ]
            code, output = run_blender(blender, script, m_args,
                                       os.path.join(out_dir, stem + "_missile.log"))
            if code == 0 and os.path.isfile(m_out):
                with open(m_rep, encoding="utf-8") as f:
                    mr = json.load(f)
                missile_info = {"tris": mr.get("dec_tris", 0), "from": mr.get("orig_tris", 0)}
            else:
                print(f"[{pack}] 导弹导出失败（exit {code}）")

        summary.append({
            "pack": pack,
            "obj": os.path.relpath(os.path.abspath(obj), os.getcwd()),
            "orig_tris": rep.get("orig_tris", 0),
            "dec_tris": rep.get("dec_tris", 0),
            "parts": len(rep.get("parts", [])),
            "missiles_removed": rep.get("missiles", {}).get("tris", 0),
            "missile_tris": (missile_info or {}).get("tris", 0),
            "seconds": rep.get("seconds", 0),
            "output": os.path.relpath(out_obj, os.getcwd()),
        })
        print(f"[{pack}] {stem}: {rep.get('orig_tris', 0):,} -> {rep.get('dec_tris', 0):,} tris, "
              f"{len(rep.get('parts', []))} 部件, 导弹 {summary[-1]['missile_tris']:,} tris")

    print(f"[{pack}] 完成，用时 {time.time() - t0:.1f}s")
    return ok


# ---------------------------------------------------------------------------
# 入口
# ---------------------------------------------------------------------------

def main() -> int:
    # Windows 控制台默认 GBK，中文日志会乱码；能改就改成 UTF-8
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass

    ap = argparse.ArgumentParser(description="批量降面 RVP-model 中的 OBJ")
    ap.add_argument("--models-root", default=DEFAULT_MODELS_ROOT)
    ap.add_argument("--pack", action="append", default=[], help="包名，可重复；缺省配合 --all")
    ap.add_argument("--all", action="store_true", help="处理 models-root 下所有包")
    ap.add_argument("--list", action="store_true", help="只列出可选包")
    ap.add_argument("--blender", default=DEFAULT_BLENDER)
    ap.add_argument("--script", default=os.path.join("scripts", "model_decimate", "decimate_obj_blender.py"))
    ap.add_argument("--src-root", default=DEFAULT_SRC)
    ap.add_argument("--out-root", default=DEFAULT_OUT)
    ap.add_argument("--target", type=int, default=30000, help="整车目标三角形（大块结构件另有下限）")
    ap.add_argument("--missile-target", type=int, default=1200, help="单枚导弹目标三角形")
    ap.add_argument("--floor", type=int, default=80, help="单部件保底三角形")
    ap.add_argument("--structural-min", type=float, default=0.2,
                    help="车体/炮塔/炮管大件最低保留比例，默认 0.2；低于它会撕开面板")
    ap.add_argument("--weld", type=float, default=0.0005,
                    help="降面前按距离焊接重合顶点（米），默认 0.0005；0=不焊")
    ap.add_argument("--margin", type=float, default=0.05, help="炮塔包围盒外扩（米）")
    ap.add_argument("--merge", choices=("auto", "none"), default="auto")
    ap.add_argument("--missile-prefix", default="9m133_rocket#",
                    help="导弹对象名前缀（逗号分隔），用于区分弹体与发射筒")
    ap.add_argument("--force", action="store_true", help="重解压/重跑已存在的输出")
    ap.add_argument("--dry-run", action="store_true", help="只打印命令")
    args = ap.parse_args()

    packs = list_packs(args.models_root)
    if args.list:
        print("可用模型包：")
        for p in packs:
            print("  " + p)
        return 0
    if args.all:
        selected = packs
    elif args.pack:
        selected = args.pack
    else:
        print("用 --pack <包名> 或 --all；--list 查看可选包", file=sys.stderr)
        return 2

    if not os.path.isfile(args.script):
        print(f"找不到 Blender 侧脚本：{args.script}", file=sys.stderr)
        return 2
    blender = find_blender(args.blender)
    os.makedirs(args.src_root, exist_ok=True)
    os.makedirs(args.out_root, exist_ok=True)

    summary: list = []
    failed = []
    for pack in selected:
        try:
            if not process_pack(blender, os.path.abspath(args.script), args.models_root, pack,
                                args.src_root, args.out_root, args, summary):
                failed.append(pack)
        except SystemExit as e:
            print(f"[{pack}] {e}")
            failed.append(pack)

    if summary:
        summary_path = os.path.join(args.out_root, "summary.json")
        with open(summary_path, "w", encoding="utf-8") as f:
            json.dump(summary, f, ensure_ascii=False, indent=2)
        total_orig = sum(s["orig_tris"] for s in summary)
        total_dec = sum(s["dec_tris"] for s in summary)
        print("\n== 汇总 ==")
        print(f"{'包':28s} {'原始':>10s} {'成品':>10s} {'比例':>7s} {'部件':>4s} {'导弹':>6s}")
        for s in summary:
            ratio = s["dec_tris"] / s["orig_tris"] * 100 if s["orig_tris"] else 0
            print(f"{s['pack'][:28]:28s} {s['orig_tris']:10,d} {s['dec_tris']:10,d} "
                  f"{ratio:6.1f}% {s['parts']:4d} {s['missile_tris']:6,d}")
        print(f"{'合计':28s} {total_orig:10,d} {total_dec:10,d}")
        print(f"summary: {summary_path}")

    if failed:
        print("\n失败：" + "、".join(failed), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
