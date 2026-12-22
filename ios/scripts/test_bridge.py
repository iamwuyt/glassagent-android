#!/usr/bin/env python3
"""Kiểm thử chéo: phần lõi của app iPhone nói chuyện với cầu nối PC thật và một điện thoại Android giả.

    python3 scripts/test_bridge.py <thư mục backend của GlassAgent-Workspace> [lệnh chạy test...]
"""
import asyncio
import hashlib
import inspect
import json
import os
import ssl
import sys
import tempfile
from pathlib import Path

backend = Path(sys.argv[1]).resolve()
command = sys.argv[2:] or ["swift", "test", "--filter", "IntegrationTests"]
sys.path.insert(0, str(backend))

import websockets  # noqa: E402

from mobile_bridge import MobileBridge  # noqa: E402

PORT = 47770
KEYS = [{"provider": "groq", "key": "gsk_tu_pc", "label": ""}, {"provider": "mistral", "key": "m", "label": ""}]


async def android(bridge, ready):
    ctx = ssl.create_default_context()
    ctx.check_hostname, ctx.verify_mode = False, ssl.CERT_NONE
    async with websockets.connect(f"wss://127.0.0.1:{bridge.tls_port}/mobile-bridge", ssl=ctx, proxy=None) as ws:
        async def send(kind, payload, to=None):
            await ws.send(json.dumps({"type": kind, "payload": payload, **({"to": to} if to else {})}))

        await send("auth_hello", {
            "token": bridge.token, "deviceName": "Android giả", "proto": 2, "platform": "android", "osVersion": "16",
            "deviceKey": "android-gia-123", "caps": ["agent", "skills", "files", "keys", "clipboard"],
        })
        async for text in ws:
            m = json.loads(text)
            p, back = m["payload"], m.get("from")
            if m["type"] == "auth_ok":
                ready.set()
            elif m["type"] == "skill_list_request":
                await send("skill_list", {"skills": [{"id": "sk_1", "name": "Điểm danh", "trigger": ""}]}, back)
            elif m["type"] == "agent_dispatch" and p.get("prompt") == "ra lệnh lại cho iPhone":
                await send("agent_dispatch", {"cmdId": "tu-android", "prompt": "nhắc uống nước"}, back)
            elif m["type"] == "agent_dispatch":
                await send("cmd_status", {"cmdId": p["cmdId"], "state": "running"}, back)
                await send("cmd_status", {"cmdId": p["cmdId"], "state": "done", "message": "Android xong: " + (p.get("skillId") or p["prompt"])}, back)
            elif m["type"] == "cmd_status":
                # Kể lại cho iPhone biết Android đã nhận được kết quả của nó.
                await send("clipboard_sync", {"text": "iPhone báo " + p["state"] + ": " + p["message"], "source": "android"}, back)


async def main():
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        big = tmp / "Ảnh lớn.png"
        big.write_bytes(os.urandom(7_000_000))

        async def emit(_):
            pass

        async def start_agent(prompt, on_status=None):
            async def work():
                if prompt == "gửi tệp":
                    phone = next(c for c in bridge.clients.values() if c.platform == "ios")
                    await bridge.files.send_paths([str(big)], phone)
                if prompt == "ngắt mạng":
                    for c in list(bridge.clients.values()):
                        if c.platform == "ios":
                            await c.ws.close(code=1001)
                    await asyncio.sleep(0.3)
                if prompt == "xin duyệt" and on_status:
                    await on_status("approval", "Bấm Đăng", ask="q1", step=2, action="Mở trang", remaining=200, limit=300)
                    prompt_answer = await asyncio.wait_for(answers.get(), 10)
                    await on_status("done", "PC nhận: " + prompt_answer)
                    return
                if on_status:
                    await on_status("running", "")
                    await on_status("done", "PC xong: " + prompt)
            asyncio.create_task(work())
            return {"ok": True, "session_id": "s1"}

        answers = asyncio.Queue()

        async def control(session_id, action):
            answers.put_nowait(f"{session_id} {action}")
            return True

        # PC bản cũ chưa cho điều khiển từ xa.
        can_control = "control_agent" in inspect.signature(MobileBridge).parameters
        extra = {"control_agent": control} if can_control else {}
        bridge = MobileBridge(tmp / "data", emit, start_agent, key_export=lambda: KEYS, **extra)
        bridge.settings.update(port=PORT, sync_clipboard=False, receive_dir=str(tmp / "nhan"))
        await bridge.start()
        assert bridge.running and not bridge.tls_error, bridge.error or bridge.tls_error
        await asyncio.sleep(1)
        ready = asyncio.Event()
        other = asyncio.create_task(android(bridge, ready))
        await asyncio.wait_for(ready.wait(), 10)
        qr = {**bridge.pairing()["qr"], "host": "127.0.0.1", "hosts": ["127.0.0.1"]}
        env = {
            **os.environ, "GLASS_PAIRING": json.dumps(qr), "GLASS_RECEIVED": str(tmp / "nhan"),
            "GLASS_FILE_SHA": hashlib.sha256(big.read_bytes()).hexdigest(), "NO_PROXY": "127.0.0.1", "no_proxy": "127.0.0.1",
        }
        if hasattr(bridge, "new_pin"):  # PC bản cũ chưa có ghép bằng mã PIN
            env.update(GLASS_PIN=bridge.new_pin()["code"], GLASS_PORT=str(PORT))
        if can_control:
            env["GLASS_CONTROL"] = "1"
        code = await (await asyncio.create_subprocess_exec(*command, env=env)).wait()
        other.cancel()
        await bridge.stop()
        return code


sys.exit(asyncio.run(main()))
