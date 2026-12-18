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


def expires(data):
    # shortcut: 仅用于能读取本机整形队列的出口。公网中继的队列可见性和实际速率需要另行确认。
    queues = json.loads(link.command("tc", "-s", "-j", "qdisc", "show", "dev", "lo"))
    down = next(q for q in queues if q["handle"] == "10:")
    tick, sent = struct.unpack_from("!II", data, 4)
    now = time.time_ns() // 1000000
    age = ctypes.c_int32(now - sent).value
    # 三路共用原 FIFO。已有积压与固定延迟可重叠，另外计本包 95 B 的串行化时间和一刻接收余量。
    predicted = age + max(40, down["backlog"] / 6) + 95 / 6 + 50
    stale = predicted > 250
    print(json.dumps([now, tick, age, down["backlog"], round(predicted, 1), stale]), file=admissions, flush=True)
    return stale


def forward(source, target, peer):
    while True:
        data = source.recv(2048)
        if len(data) == 53 and not (target is tx and paced and expires(data)):
            target.sendto(data, peer)


def observe():
    # 仅记录私有回环上经过队列的 IPv4 头部计数及自车 tick，不记录应用内容。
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
                payload, tick = length - 20 - (packet[32] >> 4) * 4, 0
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
    link.shape(0, 0)
    tx, rx = udp_socket("127.0.0.2"), udp_socket("127.0.0.1")
    paced = False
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
        if mode in ("local", "limited", "paced"):
            limited = mode != "local"
            link.shape(40 if limited else 0, .5 if limited else 0, limited)
            paced = mode == "paced"
        row = dict(link.snapshot(), drops=link.stats(),
                   qdisc=link.command("tc", "-s", "qdisc", "show", "dev", "lo"))
        print(json.dumps(row), flush=True)
    link.stop.set()
