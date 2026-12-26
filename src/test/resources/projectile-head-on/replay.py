"""从项目根运行 python src/test/resources/projectile-head-on/replay.py prepare
再运行 ./gradlew.bat -I src/test/resources/projectile-head-on/head-on.gradle headOnReplay
最后以 summary 替代 prepare 生成逐场汇总。坐标单位为格，时间为 tick，速度输入为格/秒。
对照组复用同一批输入，在 Gradle 命令后加 -PdisableLoft，随后运行 summary-off。
"""
import csv
import math
import sys
from itertools import product
from pathlib import Path

OUT = Path("build/head-on-life")
WEAPONS = ("pl_15", "f22a_aim260a", "f16_aim120d")


def cases():
    """依次为武器、发射高度、载机速度、目标 XYZ、目标速度、偏离反向航线的角度。"""
    return product(WEAPONS, [200], [20, 80], [0, -100], [100, 200, 300],
                   [400, 600, 900, 1200, 1400], [60, 80, 100], [0, 10, 25, 40])


def prepare():
    folder = OUT / "weapons"
    folder.mkdir(parents=True, exist_ok=True)
    for key in WEAPONS:
        source, = Path("limitless_vehicle").glob(f"*/data/*/weapons/{key}.json")
        (folder / source.name).write_bytes(source.read_bytes())
    with (OUT / "cases.csv").open("w", newline="") as stream:
        csv.writer(stream, lineterminator="\n").writerows(cases())


def summarize(case, folder="runs"):
    name = "_".join(map(str, case))
    with (OUT / folder / (name + ".csv")).open() as stream:
        rows = list(csv.DictReader(stream))
    assert rows[-1]["end"] and all(int(row["tick"]) == i for i, row in enumerate(rows)), name
    distance = [math.dist([float(p[a]) for a in "xyz"], [float(p["t"+a]) for a in "xyz"]) for p in rows]
    # 以离散距离第一次局部最小值标记交会。若提前触发引信等，则以最后一帧代替。
    last = len(rows) - 1
    first = next((i for i in range(1, last) if distance[i-1] > distance[i] <= distance[i+1]), last)
    angle = math.radians(case[-1])
    dx, dz = math.sin(angle), -math.cos(angle)
    reverse = chase = None
    reversing = chasing = 0
    for i in range(first + 1, len(rows)):
        p = rows[i]
        vx, vz = float(p["vx"]), float(p["vz"])
        reversing = reversing + 1 if vz < 0 else 0
        if reversing == 10 and reverse is None:
            reverse = i - 9
        # 同向夹角小于约 45 度，目标在前方，自主跟踪且距离连续缩短至少十刻。
        aligned = vx*dx + vz*dz > 0.7071 * max(1e-6, math.hypot(vx, vz))
        ahead = (float(p["tx"])-float(p["x"]))*dx + (float(p["tz"])-float(p["z"]))*dz > 0
        tracking = p["caught"] == p["bound"] == "true"
        chasing = chasing + 1 if aligned and ahead and tracking and distance[i] < distance[i-1] else 0
        if chasing == 10 and chase is None:
            chase = i - 9
    capture = next((i for i, p in enumerate(rows) if p["caught"] == "true"), None)
    loop = reverse is not None and chase is not None and reverse <= chase
    peak = max(float(p["y"]) for p in rows[:first+1])
    return [name, *case, first, distance[first], peak, reverse, capture, chase, loop, last, rows[-1]["end"]]


def summary(off=False):
    data = [summarize(case, "runs-off" if off else "runs") for case in cases()]
    with (OUT / ("summary-off.csv" if off else "summary.csv")).open("w", newline="", encoding="utf-8-sig") as stream:
        writer = csv.writer(stream)
        writer.writerow("场景 武器 发射高度 载机速度 目标X 目标Y 目标Z 目标速度 偏角 交会刻 交会间距 交会前峰高 折返刻 首次捕获刻 尾追刻 折返尾追 结束刻 结束原因".split())
        writer.writerows(data)


if __name__ == "__main__":
    if sys.argv[1:] == ["prepare"]:
        prepare()
    elif sys.argv[1:] == ["summary"]:
        summary()
    elif sys.argv[1:] == ["summary-off"]:
        summary(True)
    else:
        sys.exit("replay.py prepare | summary | summary-off")
