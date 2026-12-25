#!/usr/bin/env python3
"""Bật backend PC thật (AI giả lập) rồi chạy ba bài kiểm Android nối chéo với nó.

    python .github/real-pc.py <thư mục GlassAgent-Workspace> [lệnh gradle, mặc định: gradle]

Ba bài này tự bỏ qua khi không có PC, nên chạy xong phải soát lại: bài nào bị bỏ qua cũng tính là hỏng.
"""
import asyncio
import json
import os
import subprocess
import sys
import tempfile
import time
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

import websockets

PC = Path(sys.argv[1]).resolve()
GRADLE = sys.argv[2:] or ["gradle"]
ROOT = Path(__file__).resolve().parents[1]
# Cổng dưới 32768: Linux lấy các cổng cao hơn cho kết nối đi ra, có lúc trùng thì PC không mở được cổng mã hóa.
API, BRIDGE, TOKEN = 18765, 27780, "real-pc-token-0123456789abcdef"
TESTS = ["LanLinkTest.crossDeviceWithRealPc", "FileTransferTest.roundTripWithRealPc", "TroubleTest.pinWithRealPc"]
web = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def api(method, path, body=None):
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(f"http://127.0.0.1:{API}{path}", data, {"X-Glass-Token": TOKEN, "Content-Type": "application/json"}, method=method)
    with web.open(req, timeout=15) as r:
        return json.load(r)


async def offer(video):
    """Một điện thoại giả nối vào để PC có chỗ gửi tệp, trả về mã tệp PC vừa mời tải."""
    async with websockets.connect(f"ws://127.0.0.1:{BRIDGE}/mobile-bridge", proxy=None) as ws:
        token = api("GET", "/api/mobile/status")["qr"]["token"]
        await ws.send(json.dumps({"type": "auth_hello", "payload": {
            "token": token, "deviceName": "Android giả", "proto": 2, "platform": "android", "osVersion": "14", "deviceKey": "android-gia-ci", "caps": ["files"]}}))
        while json.loads(await asyncio.wait_for(ws.recv(), 10))["type"] != "auth_ok":
            pass
        sent = await asyncio.to_thread(api, "POST", "/api/mobile/files/send", {"paths": [str(video)]})
        assert sent["ok"], sent
        return token, sent["sent"][0]["id"]


def check():
    """Đọc báo cáo của gradle: đủ ba bài, không bài nào hỏng hay bị bỏ qua."""
    for test in TESTS:
        cls, name = test.split(".")
        report = ROOT / f"app/build/test-results/testDebugUnitTest/TEST-com.glassagent.android.{cls}.xml"
        case = next((c for c in ET.parse(report).iter("testcase") if c.get("name") == name), None)
        if case is None or len(case.findall("skipped") + case.findall("failure") + case.findall("error")):
            sys.exit(f"::error::{test} không chạy được với PC thật")
        print(f"Đạt với PC thật: {test} ({case.get('time')} giây)")


def main():
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        (tmp / "nhan").mkdir()
        (tmp / "data").mkdir()
        video = tmp / "tu-may-tinh.mp4"  # đường dẫn không dấu để máy nào cũng đọc được
        video.write_bytes(os.urandom(3_000_000))
        log = open(tmp / "pc.log", "w+", encoding="utf-8")
        env = {**os.environ, "GLASS_AUTH_TOKEN": TOKEN, "GLASS_PORT": str(API), "APPDATA": str(tmp / "data"), "PYTHONUTF8": "1"}
        pc = subprocess.Popen([sys.executable, "tests/e2e_server.py"], cwd=PC / "backend", env=env, stdout=log, stderr=log)
        try:
            for _ in range(60):
                try:
                    api("GET", "/api/health")
                    break
                except OSError:
                    time.sleep(1)
            api("PUT", "/api/mobile/settings", {"enabled": True, "port": BRIDGE, "receive_dir": str(tmp / "nhan")})
            for _ in range(20):
                state = api("GET", "/api/mobile/status")
                if state["running"] and state["qr"].get("tlsPort"):
                    break
                time.sleep(0.5)
            else:
                sys.exit(f"::error::PC chưa mở được cầu nối: {state['error']} {state['tls_error']}")
            token, file_id = asyncio.run(offer(video))
            pin = api("POST", "/api/mobile/pin")["code"]
            qr = {**state["qr"], "host": "127.0.0.1", "hosts": ["127.0.0.1"]}
            env = {
                **os.environ, "GLASS_REAL_LINK": json.dumps(qr), "GLASS_REAL_PC": f"{BRIDGE}|{token}|{file_id}|{video}",
                "GLASS_REAL_PIN": f"127.0.0.1:{BRIDGE} {pin}",
            }
            args = [a for t in TESTS for a in ("--tests", f"com.glassagent.android.{t}")]
            code = subprocess.run([*GRADLE, "testDebugUnitTest", "--rerun", *args, "--stacktrace"], cwd=ROOT, env=env).returncode
            if code:
                sys.exit(code)
            check()
        except BaseException:
            log.seek(0)
            print("--- Nhật ký PC ---\n" + log.read()[-6000:])
            raise
        finally:
            pc.terminate()
            pc.wait(10)


main()
