"""WSL 隔离出口。复用 BFMC 的两条 TCP 转发、TCP_INFO 和 netem，UDP 接入同一下行队列。"""
import ctypes
import json
import socket
import struct
import sys
import threading
import time
from pathlib import Path

sys.path.insert(0, "scripts/qa")
import n2a_link as link


def udp_socket(host):
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.bind((host, 0))
    return sock


def shape(mode):
    limited = mode != "local"
    if not split:
        link.shape(40 if limited else 0, .5 if limited else 0, limited)
        return
    # 三组都经过同一父限速器。保障份额来自总预算，空闲时另一队列可以借用。
    tc = link.command
    ceiling = "48kbit" if limited else "1gbit"
    for parent, cid, rate, priority in (("30:", "1", 48000, 0), ("30:1", "11", 3800, 0), ("30:1", "12", 44200, 1)):
        tc("tc", "class", "replace", "dev", "lo", "parent", parent, "classid", "30:" + cid, "htb",
           "rate", f"{rate}bit" if limited else "500mbit" if cid != "1" else ceiling, "ceil", ceiling,
           "burst", "95" if limited else "16000", "cburst", "95" if limited else "16000",
           "quantum", "1514", "prio", str(priority))
    for parent, handle in (("30:12", "10:"), ("30:11", "11:"), ("1:2", "20:")):
        tc("tc", "qdisc", "replace", "dev", "lo", "parent", parent, "handle", handle, "netem",
           "delay", "40ms" if limited else "0ms", "loss", "0.5%" if limited and handle != "20:" else "0%")


def expires(data, reserved):
    # shortcut: 仅用于能读取本机整形队列的出口。公网中继的队列可见性和实际速率需要另行确认。
    queues = json.loads(link.command("tc", "-s", "-j", "qdisc", "show", "dev", "lo"))
    down = next(q for q in queues if q["handle"] == ("11:" if reserved else "10:"))
    tick, sent = struct.unpack_from("!II", data, 4)
    now = time.time_ns() // 1000000
    age = ctypes.c_int32(now - sent).value
    # 只估算本包前方的队列。保障帧仍须通过原有时效检查，实际到达还会受在发 TCP 包影响。
    predicted = age + max(40, down["backlog"] / 6) + 95 / 6 + 50
    stale = predicted > 250
    print(json.dumps([now, tick, age, down["backlog"], round(predicted, 1), stale]), file=admissions, flush=True)
    return stale


def forward(source, target, peer):
    while True:
        data = source.recv(2048)
        if len(data) != 53:
            continue
        reserved = target is tx and guarantee and struct.unpack_from("!I", data, 4)[0] % 4 == 0
        if target is tx and paced and expires(data, reserved):
            continue
        if reserved:
            # 只在私有网络内逐包标记，同一套接字的其他快照仍使用普通队列。
            target.sendmsg([data], [(socket.IPPROTO_IP, socket.IP_TOS, struct.pack("i", 0x10))], 0, peer)
        else:
            target.sendto(data, peer)


def observe():
    # 仅记录私有回环上经过队列的 IPv4 头部计数及自车 tick，不记录应用内容。
    origins = {}
    with open(log, "w", buffering=1) as out:
        while True:
            packet, addr = capture.recvfrom(96)
            if addr[2] != socket.PACKET_HOST or packet[12:16] != socket.inet_aton("127.0.0.2"):
                continue
            now = time.time_ns() // 1000
            length, port = struct.unpack_from("!H", packet, 2)[0], struct.unpack_from("!H", packet, 20)[0]
            if packet[9] == 17:
                lane, payload, tick = "udp", length - 28, struct.unpack_from("!I", packet, 32)[0]
            elif packet[9] == 6:
                lane = port
                # TCP 末列保存流内字节偏移，便于识别重传、乱序与压缩帧跨段。
                seq = struct.unpack_from("!I", packet, 24)[0]
                if packet[33] & 2:
                    origins[port] = seq + 1
                payload = length - 20 - (packet[32] >> 4) * 4
                tick = (seq - origins[port]) % 2**32 if payload and port in origins else -1
            else:
                continue
            print(json.dumps([now, lane, length, payload, tick]), file=out)


def worker(fn, *args):
    threading.Thread(target=fn, args=args, daemon=True).start()


if __name__ == "__main__":
    main, aux, client = map(int, sys.argv[1:4])
    log = sys.argv[4]
    # 仅边界套接字属于宿主网络，内段三路下行同源 127.0.0.2，反向 TCP 走另一个延迟队列。
    outer = [(name, link.listener("127.0.0.1"), port, [socket.socket() for _ in range(8)])
             for name, port in (("main", main), ("auxiliary", aux))]
    boundary = udp_socket("127.0.0.1")
    if ctypes.CDLL(None).unshare(0x40000000) != 0:
        raise RuntimeError("Cannot isolate shared network")
    link.command("ip", "link", "set", "lo", "mtu", "1500", "up")
    link.command("tc", "qdisc", "add", "dev", "lo", "root", "handle", "1:", "prio", "bands", "2", "priomap", *(["1"] * 16))
    link.command("tc", "filter", "add", "dev", "lo", "protocol", "ip", "parent", "1:", "prio", "1", "u32",
                 "match", "ip", "src", "127.0.0.2/32", "flowid", "1:1")
    split = "--five" in sys.argv[5:]
    if split:
        # 限制私有回环的分段合并，避免 HTB 一次放行多段 TCP 后再等待令牌补足。
        link.command("ip", "link", "set", "dev", "lo", "gso_max_size", "1500", "gso_max_segs", "1")
        link.command("tc", "qdisc", "add", "dev", "lo", "parent", "1:1", "handle", "30:", "htb", "default", "12")
    shape("local")
    if split:
        link.command("tc", "filter", "add", "dev", "lo", "parent", "30:", "protocol", "ip", "prio", "1",
                     "u32", "match", "ip", "protocol", "17", "0xff", "match", "ip", "tos", "0x10", "0xfc",
                     "flowid", "30:11")
    tx, rx = udp_socket("127.0.0.2"), udp_socket("127.0.0.1")
    paced = guarantee = False
    admissions = Path(log).with_name("admissions.jsonl").open("w")
    capture = socket.socket(socket.AF_PACKET, socket.SOCK_DGRAM, socket.htons(0x0800))
    capture.bind(("lo", 0x0800))
    link.peers, link.stop = {}, threading.Event()
    worker(observe)
    worker(forward, boundary, tx, rx.getsockname())
    worker(forward, rx, boundary, ("127.0.0.1", client))
    for route in outer:
        worker(link.serve, *route)
    worker(link.monitor)
    print(json.dumps(dict(main=outer[0][1].getsockname()[1], auxiliary=outer[1][1].getsockname()[1],
                          udp=boundary.getsockname()[1], source=tx.getsockname())), flush=True)
    for line in sys.stdin:
        mode = line.strip()
        if mode in ("local", "limited", "paced", "five"):
            shape(mode)
            guarantee = mode == "five" and split
            paced = mode in ("paced", "five")
        row = dict(link.snapshot(), drops=link.stats(),
                   qdisc=link.command("tc", "-s", "qdisc", "show", "dev", "lo"))
        if split:
            row["classes"] = link.command("tc", "-s", "class", "show", "dev", "lo")
        print(json.dumps(row), flush=True)
    link.stop.set()
