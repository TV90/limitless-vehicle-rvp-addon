"""复用 BFMC 的连续 Zstd 回放。只保存业务类型、关联号和长度，不保存联机正文。"""
from bisect import bisect_right
from pathlib import Path
import json
import re
import struct
import subprocess
import tempfile
import zipfile

import main_traffic as mt
from hot_chunks import q


def describe(kind, name, data):
    _, i = mt.varint(data, 0)
    _, i = mt.varint(data, i)
    if name == "ClientboundSetTimePacket":
        return struct.unpack_from(">q", data, i)[0]
    if name in ("ClientboundCommandSuggestionsPacket", "ServerboundCommandSuggestionPacket"):
        return mt.varint(data, i)[0]
    if kind in ("entity", "vehicle", "rvp"):
        return mt.entity_ids(name, data)
    return None


def replay(root, streams, inspect_parts=False):
    log = q.text(root / "forge-server.log")
    traces = [json.loads(s) for s in (root / "tcp.jsonl").read_bytes().splitlines()]
    warm = "parent" if (root / "thresholds.json").is_file() else "child"
    begin = q.read(root / f"warm-shared-0-{warm}.json")["keys"][0][0] * 1000
    peer = max((port for port, d in streams if d), key=lambda port: len(streams[port, True]))
    with tempfile.TemporaryDirectory(dir=root) as tmp, zipfile.ZipFile(q.ZSTD) as mod:
        lib, = (n for n in mod.namelist() if re.fullmatch(r"META-INF/jarjar/zstd-jni-[\d.-]+\.jar", n))
        jar = Path(tmp) / "zstd-jni.jar"
        jar.write_bytes(mod.read(lib))
        subprocess.run([q.JAVA_HOME / "bin/javac.exe", "-encoding", "UTF-8", "-cp", jar, "-d", tmp,
                        Path(mt.__file__).with_name("ZstdReplay.java")], check=True)
        for down, side in [(True, "down"), (False, "up")]:
            flow = "CLIENTBOUND" if down else "SERVERBOUND"
            types = {int(k): v.split(".")[-1] for k, v in re.findall(r"QA_PLAY " + flow + r" (\d+) (\S+)", log)}
            console = log if down else q.text(root / "client.log")
            level = int(re.findall(r"outbound Zstd active .*?level=(\d+), vanilla_compress=false, encrypted=false", console)[-1])
            starts, times, high = [], [], 0
            for t, lane, d, port, seq, ack, flags, n, window in traces:
                if lane != "main" or port != peer or d != down:
                    continue
                if flags & 2:
                    base = seq + 1
                if n:
                    pos = (seq - base) % 2**32
                    assert pos <= high
                    if pos + n > high:
                        starts.append(high)
                        times.append(t)
                        high = pos + n
            stream = streams[peer, down]
            assert len(stream) == high
            offsets, raw, compressed = mt.decode(stream, Path(tmp), level)
            first = next(i for i, pos in enumerate(offsets) if times[bisect_right(starts, pos)-1] >= begin)
            parts = [list(mt.packets(frame, types)) for frame in raw[first:]]
            # 各帧实际长度已逐字节复压核对。混合帧按逐消息连续复压长度分摊，不能视为独立线上包。
            blocks = [body for frame in parts for _, _, body in frame]
            weights = iter(map(len, mt.codec(Path(tmp), level, raw[:first] + blocks)[first:]))
            with (root / f"business-{side}.jsonl").open("w", encoding="utf8") as out:
                for j, frame in enumerate(parts, first):
                    pos, wire = offsets[j], len(compressed[j]) + 12
                    a, b = (bisect_right(starts, i) - 1 for i in (pos, pos + wire - 1))
                    messages = [[k, n, describe(k, n, data), next(weights)] for k, n, data in frame]
                    total = sum(m[-1] for m in messages)
                    for m in messages:
                        m[-1] = round(m[-1] * wire / total, 6)
                    out.write(json.dumps(dict(us=times[a], lastUs=times[b], offset=pos, wire=wire,
                                              raw=len(raw[j]), segment=a, lastSegment=b, messages=messages)) + "\n")
            print(side, len(parts), "frames", len(blocks), "messages", flush=True)
            if down and inspect_parts:
                from part_fields import measure
                measure(root, parts, lambda blocks: mt.codec(Path(tmp), level, raw[:first] + blocks)[first:])
