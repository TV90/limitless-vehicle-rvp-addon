"""仅在联机结束后处理自车 vehicle#106。非自车消息和原始发送批次保持原样。"""
import json
import math
import struct

from hot_chunks import q
from main_traffic import varint
from vehicle_fields import encode_size


def split(data):
    size, start = varint(data, 0)
    _, i = varint(data, start)
    channel, i = varint(data, i)
    assert i + channel < len(data) and data[i + channel] == 106 and start + size == len(data)
    i += channel + 1
    eid, part = struct.unpack_from(">ii", data, i)
    head = data[start:i + 8]
    count, i = varint(data, i + 8)
    fields = []
    for _ in range(count):
        j = i
        index, = struct.unpack_from(">i", data, i)
        typ, i = varint(data, i + 4)
        version, i = varint(data, i)
        k = i
        if typ == 4:
            n, i = varint(data, i)
            i += n
        else:
            i += {0: 1, 1: 4, 2: 4, 3: 8, 5: 12}[typ]
        fields.append((index, typ, version, data[k:i], data[j:i]))
    assert i == len(data) and fields
    return eid, part, head, fields


def rebuild(head, fields):
    if not fields:
        return b""
    body = head + encode_size(len(fields)) + b"".join(fields)
    return encode_size(len(body)) + body


def number(typ, value):
    if typ in (2, 3):
        return struct.unpack(">f" if typ == 2 else ">d", value)[0]
    return None


def measure(root, parts, compress):
    frames = [json.loads(line) for line in (root / "business-down.jsonl").read_bytes().splitlines()]
    assert len(parts) == len(frames)
    original = [b"".join(packet for _, _, packet in batch) for batch in parts]
    savings = {}
    with (root / "part-fields.jsonl").open("w", encoding="utf8") as out:
        for path in sorted(root.glob("five-*-link.json")):
            tag = path.name.removesuffix("-link.json")
            motion = q.read(root / (tag + ".json"))
            lo = motion["keys"][0][0] * 1000
            hi = q.read(path)["after"]["before"]
            window = [j for j, f in enumerate(frames) if lo <= f["us"] < hi]
            records = {}
            previous = {}
            for j in window:
                for k, (_, name, data) in enumerate(parts[j]):
                    if name != "vehicle#106":
                        continue
                    eid, part, head, fields = split(data)
                    assert rebuild(head, [f[-1] for f in fields]) == data
                    if eid != motion["vehicle"]:
                        continue
                    records[j, k] = part, head, fields
                    weight = frames[j]["messages"][k][-1]
                    total = sum(len(f[-1]) for f in fields)
                    for idx, typ, ver, value, entry in fields:
                        key = part, idx
                        old = previous.get(key)
                        previous[key] = value
                        v = number(typ, value)
                        delta = abs(v - number(typ, old)) if old is not None and v is not None else None
                        row = dict(tag=tag, frame=j, message=k, entity=eid, part=part, size=varint(data, 0)[0],
                                   index=idx, serializer=typ, version=ver, value=bool(value[0]) if typ == 0 else v, delta=delta,
                                   first=old is None, same=old == value, bytes=len(entry), estimate=weight*len(entry)/total)
                        out.write(json.dumps(row) + "\n")
            # 每个窗口单独继承原始字典。版本只用于排序，比较数值时排除版本自身的变化。
            assert records
            angles = (root / "angles.json").exists()
            if angles:
                # 只复压原始组。固定相同的背景流量和帧边界，隔离短窗口间悬挂、区块负载的差异。
                epsilon = q.read(root / "angles.json")[int(tag.split("-")[2])]
                if epsilon:
                    continue
                log = q.text(root / "forge-server.log")
                for index, name in enumerate(("turret", "missile")):
                    prefix = f"PART_SCHEMA {motion['vehicle']} rvp:lav25 {index} {name} "
                    assert any(prefix + kind + " " in log for kind in ("WeaponUnit", "ServerWeapon"))
                records = {k: v for k, v in records.items() if v[0] in (0, 1)}
                assert records and all(idx in (3, 4) and typ == 2 for _, _, fields in records.values()
                                       for idx, typ, *_ in fields)
            elif (root / "thresholds.json").exists():
                continue  # 实际过滤组只看实发流量，避免重复做反事实复压。
            results = {}
            for threshold in ((0, .05) if angles else (0, .0001, .001, .01, None)):
                kept, changed = {}, {}
                removed = dropped = 0
                for (j, k), (part, head, fields) in records.items():
                    rest = []
                    for idx, typ, ver, value, entry in fields:
                        key = part, idx
                        last = kept.get(key)
                        # 只与上次保留值比较，禁止用逐刻相邻差吞掉累计变化。
                        same = last == value
                        if threshold and last is not None and typ in (2, 3):
                            diff = abs(number(typ, value) - number(typ, last))
                            if angles:
                                same |= math.isfinite(diff) and abs(math.remainder(diff, 360)) < threshold
                            else:
                                same |= math.isfinite(diff) and diff <= threshold
                        if threshold is None or same:
                            removed += 1
                        else:
                            kept[key] = value
                            rest.append(entry)
                    changed[j, k] = rebuild(head, rest)
                    dropped += not rest
                before = sum(frames[j]["wire"] for j in window)
                after = before
                if removed:
                    batches = [b"".join(changed.get((j, k), msg[2]) for k, msg in enumerate(parts[j])) for j in window]
                    sizes = compress(original[:window[0]] + [b for b in batches if b])[window[0]:]
                    after = sum(len(z) + 12 for z in sizes)
                results["omit" if threshold is None else str(threshold)] = dict(
                    before=before, after=after, saved=before-after, removed=removed, dropped=dropped)
            savings[tag] = results
    if savings:
        q.save(root / "part-savings.json", savings)
