"""在 BFMC 根目录运行 python <本脚本> <同版 RVP all.jar> [--shared | --n3 | --five | --traffic | --parts | --suspension | --aim]。仅用于单客户端回环夹具。"""
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack
from pathlib import Path
import json, os, re, shutil, socket, subprocess, sys, threading, time, zipfile

sys.path.insert(0, str(Path.cwd() / "scripts/qa"))
from hot_uav import q, uav as u, instrument
from hot_wire import wire
import n2a_uav

SRC = Path(__file__).resolve().parent
SERVER = q.HERE / "forge-server"
AIM = "--aim" in sys.argv[2:]
WHEELS = AIM or "--suspension" in sys.argv[2:]
PARTS = WHEELS or "--parts" in sys.argv[2:]
TRAFFIC = PARTS or "--traffic" in sys.argv[2:]
FIVE = TRAFFIC or "--five" in sys.argv[2:]
N3 = FIVE or "--n3" in sys.argv[2:]
SHARED = N3 or "--shared" in sys.argv[2:]


def shared_link(stack, root, main, auxiliary, client_port, streams):
    def wsl(path):
        return "/mnt/" + path.drive[0].lower() + path.as_posix()[2:]

    ports = []
    for endpoint in (main, auxiliary):
        relay = q.Relay(0, endpoint, nodelay=True)
        if endpoint == main:
            relay.qa_streams = streams
        stack.callback(relay.close)
        ports.append(str(relay.listener.getsockname()[1]))
    log = stack.enter_context((root / "kernel.jsonl").open("wb"))
    proc = subprocess.Popen(["wsl.exe", "-d", "Ubuntu", "-u", "root", "--exec", "python3", "-B", "-u",
                             wsl(SRC / "shared_link.py"), *ports, str(client_port), wsl(root / "ip.jsonl"),
                             *(["--five"] if FIVE else [])],
                            cwd=q.REPO, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=log,
                            text=True, creationflags=subprocess.CREATE_NO_WINDOW)

    def close():
        proc.stdin.close()
        assert proc.wait(timeout=10) == 0

    stack.callback(close)
    listeners = json.loads(proc.stdout.readline())
    q.save(root / "listeners.json", listeners)

    def control(mode):
        start = time.time_ns() // 1000
        proc.stdin.write(mode + "\n")
        proc.stdin.flush()
        row = json.loads(proc.stdout.readline())
        row.update(before=start, after=time.time_ns() // 1000)
        return row

    return control, ("127.0.0.1", listeners["main"]), ("127.0.0.1", listeners["auxiliary"])


class DownRelay(q.Relay):
    """只在主连接的专服到客户端方向暂停交付。上行线程、辅助连接和 UDP 均不动。"""
    until = 0

    def pump(self, source, target, downstream):
        if downstream and self.record_bytes and self is DownRelay.main:
            relay = self

            class Gate:
                def sendall(self, data):
                    delay = relay.until - time.perf_counter()
                    if delay > 0:
                        relay.mark("hold", size=len(data))
                        relay.stopped.wait(delay)
                        relay.mark("resume")
                    target.sendall(data)

                def __getattr__(self, name):
                    return getattr(target, name)

            gate = Gate()
            try:
                super().pump(source, gate, True)
            finally:
                self.connections.discard(target)
        else:
            super().pump(source, target, downstream)

    def __init__(self, *args, **kw):
        # 现有夹具依次打开辅助和主转发，只有这两条开启逐次传输记录。
        if kw.get("record_bytes"):
            DownRelay.main = self
        super().__init__(*args, **kw)


def measure(processes, root, start, _hot, _relays, _compare, link, *_):
    server = processes[0]
    q.save(root / "network.json", link("local"))
    (root / "phase").write_text("live9", encoding="ascii")
    request = lambda action, **kw: u.request(processes, action, **kw)
    cases = [("warm", False), ("A", False), ("C", False), ("compact", False),
             ("compact", True), ("C", True), ("A", True)]
    if SHARED:
        modes = ["A", "compact", "paced"] if N3 else ["A", "compact"]
        if FIVE:
            modes = ["five"] if TRAFFIC else ["A", "paced", "five"]
        cases = [(m, False) for m in ["warm", *modes, *reversed(modes)]]
    if WHEELS:
        thresholds = [0, 0, .005, .01, .01, .005, 0]
        if AIM:
            angles = [0, 0, .05, .05, 0]
            thresholds = [.005] * len(angles)
            q.save(root / "angles.json", angles)
        cases = [("warm", False)] + [("five", False)] * (len(thresholds) - 1)
        q.save(root / "thresholds.json", thresholds)
    for i, (mode, paused) in enumerate(cases):
        label = f"{mode}-shared-{i}" if SHARED else mode + ("-held" if paused else "-local")
        if i:
            q.console(server, "effect give BfmcFlowQA minecraft:slow_falling 30 0 true")
            q.console(server, "execute at BfmcFlowQA run tp BfmcFlowQA 344 112 360 0 0")
            q.wait(processes, lambda: abs(request("status")["x"] - 344) < 2, 30, "origin")
            start = u.ready_fixture(processes, "start")
            q.wait(processes, lambda: request("status")["vehicle"] == start["parent"]["id"], 30, "mount")
            q.save(root / (label + "-cleared.json"), u.fixture(server, "clear_mobs"))
        q.save(root / (label + "-start.json"), start)
        # 换乘夹具在无人机前方 48 格放了一面取色墙。只清理本次夹具在空中生成的标记方块。
        x, y, z = (int(start["child"][k]) for k in "xyz")
        assert start["dimension"].startswith("bfmc:arena_slot_") and (x, y, z) == (-856, 150, 360)
        q.console(server, f"execute at BfmcFlowQA run fill {x-16} {y} {z+48} {x+16} {y+8} {z+48} minecraft:air replace minecraft:magenta_concrete")
        for role in (("parent",) if WHEELS else ("child", "parent")):
            vehicle = start[role]["id"]
            print(time.strftime("%H:%M:%S"), label, role, vehicle, flush=True)
            if not WHEELS:
                request("drive_swap")

            def ready():
                row = request("status")
                return row["vehicle"] == vehicle and not row["screen"] and row["near"] == 289

            q.wait(processes, ready, 40, "ready " + role)
            if WHEELS:
                (root / f"wheel-{vehicle}").write_text(str(thresholds[i]), encoding="ascii")
            if AIM:
                (root / f"angle-{vehicle}").write_text(str(angles[i]), encoding="ascii")
            u.fixture(server, "unpin")
            if mode in ("compact", "paced", "five"):
                (root / f"compact-{vehicle}").touch()
            if mode in ("C", "compact", "paced", "five"):
                (root / f"shadow-{vehicle}").touch()
            time.sleep(.55)
            if mode in ("C", "compact", "paced", "five"):
                # 先确认当前驾驶员确实收到验签通过的影子帧，再让服务端撤掉重复运动字段。
                log = q.CLIENT / "console.log"
                assert re.search(r"DOWN_RX \d+ %d \d+ false" % vehicle, q.text(log)), "no authenticated shadow"
                (root / f"C-{vehicle}").touch()
            time.sleep(.35)
            keys = []
            request("drive_route", udp=False)
            limited = SHARED and mode != "warm"
            window = {}
            try:
                if limited:
                    # 已建立驾驶授权并完成影子验签。只在驾驶期间启用共同出口，串行试验间排空尾包。
                    if mode == "five":
                        (root / "five").touch()
                    if mode in ("paced", "five"):
                        (root / "batch").touch()
                    window["before"] = link(mode if mode in ("paced", "five") else "limited")
                    rules = window["before"]["qdisc"]
                    if FIVE:
                        assert rules.count("delay 40ms") == 3 and rules.count("loss 0.5%") == 2
                        assert "rate 48Kbit" in window["before"]["classes"]
                    else:
                        assert rules.count("delay 40ms") == 2 and "loss 0.5% rate 48Kbit" in rules
                # 直路有限，两档暂停各做一次左转和右转。用客户端实际按键时间排除轮询耗时。
                directions = (-1, 1) if WHEELS else (-1, 1, -1, 1)
                for j, direction in enumerate(directions):
                    hold = (200, 500, 500, 200)[j] if paused else 0
                    if hold:
                        DownRelay.main.until = time.perf_counter() + hold / 1000
                        DownRelay.main.mark("arm", ms=hold)
                    # 在路边台阶前完成左右急转与制动，留出松刹后的回稳时间。
                    steps = ((direction, .54), (0, .41))
                    if WHEELS:
                        steps = ((direction, .58), (0, .2)) if j == 0 else ((direction, .68), (0, .75))
                    for steer, dwell in steps:
                        brake = WHEELS and j == 1 and steer == 0
                        if brake:
                            (root / "brake").touch()
                        row = request("drive_key", steer=steer, forward=not brake and (role == "parent" or steer == -1))
                        assert row["vehicle"] == vehicle
                        keys.append([row["key_ms"], steer, hold if steer else 0])
                        if AIM and len(keys) == 1:
                            (root / f"aim-{vehicle}").touch()
                        time.sleep(max(0, row["key_ms"] / 1000 + dwell - time.time()))
                        if brake:
                            (root / "brake").unlink()
                            # 制动后在同一弱网窗口完成静止两次反向瞄准和小步微调。
                            time.sleep(3 if AIM else .8)
                if limited:
                    window["after"] = link("sample")
                    # 在同样受限的出口留一段观察期，区分迟到的游戏消息和解限后才追上的消息。
                    time.sleep(1.2)
            finally:
                (root / "brake").unlink(missing_ok=True)
                if limited:
                    window["tail"] = link("sample")
                    window["release"] = link("local")
                    (root / "batch").unlink(missing_ok=True)
                    (root / "five").unlink(missing_ok=True)
                    q.save(root / f"{label}-{role}-link.json", window)
                motion = request("drive_end")
                motion.update(keys=keys, end=time.time_ns() // 1000000)
                q.save(root / f"{label}-{role}.json", motion)
                if limited:
                    time.sleep(1.5)
        if i < len(cases) - 1:
            q.console(server, "effect give BfmcFlowQA minecraft:slow_falling 30 0 true")
            stopped = u.fixture(server, "stop")
            q.save(root / (label + "-server.json"), stopped)
            assert stopped["ok"] and stopped["phase"] == "stopped"
    (root / "phase").unlink()


def overlay(root, source, name):
    vehicle, = (p for p in q.runtime_mods() if p.name.startswith("ywzj_vehicle-"))
    cp = os.pathsep.join(map(str, [q.FORGE_SRG, source, vehicle, *(q.ORIGIN / "libraries").rglob("*.jar")]))
    classes = root / "probe"
    subprocess.run([q.JAVA_HOME / "bin/javac.exe", "-proc:none", "-encoding", "UTF-8",
                    "-cp", cp, "-d", classes, *SRC.glob("*.java")], check=True)
    # 临时副本沿用客户端已有槽位名，真实版本与哈希另存。
    target = root / name
    shutil.copy2(source, target)
    with zipfile.ZipFile(target, "a", zipfile.ZIP_DEFLATED) as out:
        for path in classes.rglob("*.class"):
            out.write(path, path.relative_to(classes).as_posix())
    q.save(root / "rvp.json", dict(source=source.name, original=q.digest(source), tested=q.digest(target)))
    os.environ["BFMC_QA_RVP_JAR"] = str(target)
    q.paired_rvp.cache_clear()
    assert q.digest(q.paired_rvp()) == q.digest(target)


def main():
    q.require_idle()
    q.cache_unlocked(q.managed_cache())
    prefix = "suspension" if WHEELS else "drive-parts" if PARTS else "drive-traffic" if TRAFFIC else "five-udp" if FIVE else "n3-udp" if N3 else "shared-udp" if SHARED else "compact-udp"
    root = q.HERE / "results" / f"{'aim' if AIM else prefix}-{time.time_ns()}"
    root.mkdir()
    source = q.REPO / "build/libs/bfmc-core-0.1.2.jar"
    slot, = (q.CLIENT / "mods").glob("ywzj_rvp-*.jar")
    assert (SERVER / "mods" / slot.name).is_file()
    jar = Path(sys.argv[1]).resolve(strict=True)
    os.environ["BFMC_QA_RVP_JAR"] = str(jar)
    overlay(root, jar, slot.name)
    hot = instrument(source, root, False)
    if N3:
        # 分两次打入已有 HOT 和 N3 探针，第二次使用独立编译目录，避免重复打包。
        (root / "n3").mkdir()
        hot = instrument(hot, root / "n3", False, n3="shared")
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    launch = q.launch

    def start(args, directory):
        flag = "true" if directory == q.CLIENT else str(root / "unused")
        if WHEELS:
            args.insert(1, "-Drvp.wheelQA=true")
        if AIM:
            args.insert(1, "-Drvp.aimQA=true")
        if PARTS and directory != q.CLIENT:
            args.insert(1, "-Drvp.partsQA=true")
        destination = port
        if SHARED:
            args.insert(1, "-Drvp.sharedQA=true")
            if directory != q.CLIENT:
                destination = q.read(root / "listeners.json")["udp"]
                assert destination != port
                if N3:
                    # 旧夹具的 N3 与热点参数分支互斥。三组均恢复上轮相同的地形和生物条件。
                    args[1:1] = [f"-Dbfqa.hot={root / 'phase'}", "-Dbfqa.hotUav=true", "-Dbfqa.hotSizes=true",
                                 "-Dbfqa.traffic=true", "-Dbfqa.mobs=true", "-Dbfqa.fields=true"]
        args[1:1] = ["-Drvp.driveTcp=true", "-Drvp.driveTrace=true", f"-Dbfqa.attitude={flag}",
                     f"-Drvp.downQA={root}", f"-Drvp.downPort={destination}"]
        return launch(args, directory)

    q.launch, q.Relay, u.measure = start, DownRelay, measure
    if FIVE:
        console = q.console

        def deployment_console(server, command):
            # 首次部署的 5×5 可能仍属于上一视野。换队前等待落点周围 17×17 到齐，避免重生卡在加载页。
            if command == "kill " + q.PLAYER:
                def ready():
                    # 加载期间已经自然死亡时，直接交回原夹具检查部署页和换队资格。
                    if not q.read(q.CLIENT / "qa-view.json").get("deployed", True):
                        return "redeploy"
                    row = u.request([server], "status")
                    return not row["screen"] and row["near"] == 289
                if q.wait([server], ready, 60, "deployed before team change") == "redeploy":
                    return
            console(server, command)

        q.console = deployment_console
    # 仅主 TCP 暂停，保留客户端前的 TCP_NODELAY 转发器，去掉无损场景无须经过的 WSL 中继。
    n2a_uav.start_link = lambda stack, evidence, main, auxiliary, streams: (
        shared_link(stack, evidence, main, auxiliary, port, streams) if SHARED
        else (lambda mode: {"mode": mode, "wsl": False}, main, auxiliary))
    with ExitStack() as stack:
        for base in (q.CLIENT, SERVER):
            for path in (base / "mods" / source.name, base / "mods" / slot.name, base / "server.properties",
                         base / "config/ywzj_rvp-common.toml"):
                if path.is_file():
                    backup = root / (base.name + "-" + path.name)
                    shutil.copy2(path, backup)
                    stack.callback(q.replace_file, backup, path)
        # 专服侧主辅 TCP 由原夹具抓取，单独限定本轮回环 UDP 端口。
        device = next(d for d in wire.devices() if d.endswith("NPF_Loopback"))
        stats, stop = [], threading.Event()
        with (root / "udp.jsonl").open("w") as out, ThreadPoolExecutor(1) as pool:
            task = pool.submit(wire.capture, device, f"ip and udp and dst host 127.0.0.1 and dst port {port}",
                               lambda r: out.write(json.dumps([r["time_us"], r["payload_bytes"]]) + "\n"),
                               stats.append, stop)
            streams = {} if TRAFFIC else None
            try:
                u.run("forge", hot, hot_compare=root, hot_netem="fields", n3="shared" if N3 else False,
                      traffic_streams=streams)
            finally:
                stop.set()
                for base in (q.CLIENT, SERVER):
                    shutil.copy2(base / "console.log", root / (base.name + ".log"))
                task.result()
                q.save(root / "udp-capture.json", stats[-1])
    if TRAFFIC:
        from traffic_frames import replay
        replay(root, streams, PARTS)


if __name__ == "__main__":
    main()
