#!/usr/bin/env python3
"""VeloCast security probe: unauthenticated access, malformed packets, and port scan."""

from __future__ import annotations

import argparse
import concurrent.futures
import os
import socket
import struct
import subprocess
import sys
import time
from typing import Iterable, List, Optional, Set, Tuple

MAGIC_VLC2 = 0x564C4332
MSG_HELLO = 0x01
MSG_SERVER_HELLO = 0x02
MSG_AUTH_PROOF = 0x03
MSG_BYE = 0x04
MSG_PING = 0x05
MSG_PONG = 0x06
MSG_VIDEO = 0x10
MSG_ERROR = 0x14
MSG_DEVICE_INFO = 0x16
MSG_TOUCH = 0x20
MSG_KEY = 0x21

FRAME_HEADER_SIZE = 24


def recv_exact(sock: socket.socket, length: int) -> bytes:
    buf = bytearray()
    while len(buf) < length:
        chunk = sock.recv(length - len(buf))
        if not chunk:
            break
        buf.extend(chunk)
    return bytes(buf)


def read_one_frame(sock: socket.socket) -> Optional[Tuple[int, bytes]]:
    hdr = recv_exact(sock, FRAME_HEADER_SIZE)
    if not hdr:
        return None
    if len(hdr) < FRAME_HEADER_SIZE:
        raise AssertionError(f"Server returned truncated frame header ({len(hdr)} bytes)")
    msg_type, _flags, _seq, length, _pts, _cap = struct.unpack(">BBHIqq", hdr)
    if length < 0 or length > 4 * 1024 * 1024:
        raise AssertionError(f"Invalid server frame length {length}")
    payload = recv_exact(sock, length) if length > 0 else b""
    return msg_type, payload


def check_unauth(host: str, port: int, timeout: float) -> None:
    print(f"[unauth] Testing unauthenticated silent connect to {host}:{port}...")
    with socket.create_connection((host, port), timeout=timeout) as sock:
        sock.settimeout(timeout)
        try:
            data = sock.recv(64)
            if data:
                raise AssertionError(f"Server sent {len(data)} bytes without authentication")
        except socket.timeout:
            pass

    print(f"[unauth] Testing pre-auth TOUCH/KEY injection against {host}:{port}...")
    with socket.create_connection((host, port), timeout=timeout) as sock:
        sock.settimeout(timeout)
        touch_pkt = struct.pack(">BBHIff", MSG_TOUCH, 0, 1, 0, 0.5, 0.5)
        key_pkt = struct.pack(">BBHIff", MSG_KEY, 0, 2, 66, 0.0, 0.0)
        sock.sendall(touch_pkt + key_pkt)
        while True:
            try:
                frame = read_one_frame(sock)
            except socket.timeout:
                break
            if frame is None:
                break
            msg_type, _ = frame
            if msg_type in (MSG_VIDEO, MSG_DEVICE_INFO):
                raise AssertionError(f"Server emitted privileged frame type {msg_type} before auth")
            if msg_type not in (MSG_ERROR, MSG_BYE):
                raise AssertionError(f"Unexpected pre-auth server message type {msg_type}")

    print(f"[unauth] Testing bad AUTH_PROOF rejection against {host}:{port}...")
    with socket.create_connection((host, port), timeout=timeout) as sock:
        sock.settimeout(timeout)
        nonce = os.urandom(16)
        hello_payload = struct.pack(">IHI", MAGIC_VLC2, 2, 0x1F) + nonce
        hello_pkt = struct.pack(">BBHIff", MSG_HELLO, 0, 0, len(hello_payload), 0.0, 0.0)
        sock.sendall(hello_pkt + hello_payload)
        frame = read_one_frame(sock)
        if frame is None or frame[0] != MSG_SERVER_HELLO:
            raise AssertionError(f"Expected SERVER_HELLO during handshake probe, got {frame}")
        bad_proof = b"\x00" * 32
        proof_pkt = struct.pack(">BBHIff", MSG_AUTH_PROOF, 0, 1, len(bad_proof), 0.0, 0.0)
        sock.sendall(proof_pkt + bad_proof)
        while True:
            try:
                reply = read_one_frame(sock)
            except socket.timeout:
                break
            if reply is None:
                break
            if reply[0] in (MSG_VIDEO, MSG_DEVICE_INFO):
                raise AssertionError("Server streamed media after invalid AUTH_PROOF")
    print("[unauth] PASS: zero media/device data emitted; pre-auth input and bad proof rejected.")


def send_and_expect_closed_or_error(host: str, port: int, payload: bytes, label: str, timeout: float) -> None:
    with socket.create_connection((host, port), timeout=timeout) as sock:
        sock.settimeout(timeout)
        sock.sendall(payload)
        try:
            frame = read_one_frame(sock)
            if frame is not None and frame[0] not in (MSG_ERROR, MSG_BYE):
                raise AssertionError(f"{label}: expected ERROR/BYE/EOF, got type={frame[0]}")
        except (socket.timeout, ConnectionResetError, BrokenPipeError):
            pass


def check_malformed(host: str, port: int, timeout: float) -> None:
    time.sleep(1.2)
    print(f"[malformed] Sending version-1 HELLO, oversized handshake length, and unknown type to {host}:{port}...")
    old_hello = struct.pack(">IHI", MAGIC_VLC2, 1, 0x1F) + os.urandom(16)
    old_hello_pkt = struct.pack(">BBHIff", MSG_HELLO, 0, 0, len(old_hello), 0.0, 0.0) + old_hello
    send_and_expect_closed_or_error(host, port, old_hello_pkt, "version-1 HELLO", timeout)

    oversized_hello = struct.pack(">BBHIff", MSG_HELLO, 0, 0, 1024, 0.0, 0.0)
    send_and_expect_closed_or_error(host, port, oversized_hello, "oversized handshake len", timeout)

    unknown_pkt = struct.pack(">BBHIff", 0xFE, 0, 0, 0, 0.0, 0.0)
    send_and_expect_closed_or_error(host, port, unknown_pkt, "unknown message type", timeout)

    time.sleep(1.2)
    with socket.create_connection((host, port), timeout=timeout) as sock:
        sock.settimeout(timeout)
        nonce = os.urandom(16)
        valid_hello = struct.pack(">IHI", MAGIC_VLC2, 2, 0x1F) + nonce
        valid_pkt = struct.pack(">BBHIff", MSG_HELLO, 0, 0, len(valid_hello), 0.0, 0.0) + valid_hello
        sock.sendall(valid_pkt)
        reply = read_one_frame(sock)
        if reply is None or reply[0] != MSG_SERVER_HELLO:
            raise AssertionError(f"Server unhealthy after malformed probes: reply={reply}")
    print("[malformed] PASS: malformed packets rejected cleanly and server remains responsive.")


def probe_port(host: str, port: int, timeout: float) -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.settimeout(timeout)
        return sock.connect_ex((host, port)) == 0


def check_adb_listening_ports(serial: str, expected_port: int) -> None:
    cmd = ["adb", "-s", serial, "shell", "ss -tlnH 2>/dev/null || cat /proc/net/tcp /proc/net/tcp6"]
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if proc.returncode != 0:
        raise AssertionError(f"adb listening port check failed: {proc.stderr.strip()}")
    if str(expected_port) not in proc.stdout and f":{expected_port:04X}" not in proc.stdout.upper():
        print(f"[portscan] Warning: port {expected_port} not found in ss/proc output (may be bound differently).")


def check_portscan(
    host: str,
    expected_port: int,
    scan_start: int,
    scan_end: int,
    timeout: float,
    serial: Optional[str],
) -> None:
    ports = list(range(scan_start, scan_end + 1))
    print(f"[portscan] Scanning {host}:{scan_start}..{scan_end} (expecting only {expected_port})...")
    open_ports: Set[int] = set()
    with concurrent.futures.ThreadPoolExecutor(max_workers=32) as pool:
        results = pool.map(lambda p: (p, probe_port(host, p, timeout)), ports)
        for p, is_open in results:
            if is_open:
                open_ports.add(p)

    if open_ports != {expected_port}:
        raise AssertionError(f"Port scan mismatch: expected {{{expected_port}}}, found {sorted(open_ports)}")

    if serial:
        check_adb_listening_ports(serial, expected_port)
    print(f"[portscan] PASS: only intended port {expected_port} is open in [{scan_start}, {scan_end}].")


def parse_args(argv: Iterable[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="VeloCast live security verification probe")
    parser.add_argument("--host", default="127.0.0.1", help="Target server IP/host")
    parser.add_argument("--port", type=int, default=27183, help="Expected VeloCast server port")
    parser.add_argument(
        "--mode",
        choices=["all", "unauth", "malformed", "portscan"],
        default="all",
        help="Security checks to execute",
    )
    parser.add_argument("--scan-start", type=int, default=27170, help="Port scan range start")
    parser.add_argument("--scan-end", type=int, default=27200, help="Port scan range end")
    parser.add_argument("--timeout", type=float, default=1.5, help="Socket timeout in seconds")
    parser.add_argument("--serial", default=None, help="Optional ADB serial for local socket cross-check")
    return parser.parse_args(list(argv))


def main(argv: Iterable[str]) -> int:
    args = parse_args(argv)
    if args.mode in ("all", "portscan"):
        check_portscan(args.host, args.port, args.scan_start, args.scan_end, args.timeout, args.serial)
    if args.mode in ("all", "unauth"):
        check_unauth(args.host, args.port, args.timeout)
    if args.mode in ("all", "malformed"):
        check_malformed(args.host, args.port, args.timeout)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
