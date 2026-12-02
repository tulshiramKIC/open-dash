#!/usr/bin/env python3
"""Fake group-ride riders for desk testing.

Joins the app's Supabase Realtime channel "ride-<CODE>" and broadcasts `pos` events (same
payload as GroupRide.kt) for a few riders circling near a centre point.

  SUPABASE_URL=… SUPABASE_ANON=… python3 tools/fakeriders.py CODE [lat lng] [minutes]
"""
import asyncio, json, math, os, random, sys, time
import websockets

CODE = sys.argv[1].upper()
LAT = float(sys.argv[2]) if len(sys.argv) > 3 else 18.5800
LNG = float(sys.argv[3]) if len(sys.argv) > 3 else 73.9800
MINUTES = float(sys.argv[4]) if len(sys.argv) > 4 else 10
URL, KEY = os.environ["SUPABASE_URL"].rstrip("/"), os.environ["SUPABASE_ANON"]
TOPIC = f"realtime:ride-{CODE}"
RIDERS = [("Aarav", 0.006, 0.0, 32), ("Kabir", 0.010, 1.6, 41), ("Meera", 0.004, 3.1, 25), ("Rohan", 0.014, 4.4, 55)]
RIDERS = RIDERS[:int(os.environ.get("RIDERS", "4"))]   # RIDERS=2 → only the first two

async def main():
    ws_url = URL.replace("https://", "wss://") + f"/realtime/v1/websocket?apikey={KEY}&vsn=1.0.0"
    ref = 0
    def nxt():
        nonlocal ref; ref += 1; return str(ref)
    async with websockets.connect(ws_url) as ws:
        await ws.send(json.dumps({"topic": TOPIC, "event": "phx_join", "ref": nxt(),
            "payload": {"config": {"broadcast": {"self": False, "ack": False}, "presence": {"key": ""}}}}))
        print(await ws.recv())
        ids = {n: f"fake-{n.lower()}" for n, *_ in RIDERS}   # stable: reconnects don't duplicate riders
        end = time.time() + MINUTES * 60; t0 = time.time(); last_hb = 0
        while time.time() < end:
            t = time.time() - t0
            for name, r, phase, spd in RIDERS:
                a = phase + t * spd / 3600.0          # slow lap around the centre
                lat = LAT + r * math.sin(a); lng = LNG + r * math.cos(a) / math.cos(math.radians(LAT))
                brg = (math.degrees(a) + 90) % 360
                await ws.send(json.dumps({"topic": TOPIC, "event": "broadcast", "ref": nxt(), "payload": {
                    "type": "broadcast", "event": "pos", "payload": {
                        "id": ids[name], "n": name, "lat": lat, "lng": lng, "brg": brg, "spd": spd,
                        "t": int(time.time() * 1000)}}}))
            if time.time() - last_hb > 25:
                await ws.send(json.dumps({"topic": "phoenix", "event": "heartbeat", "payload": {}, "ref": nxt()}))
                last_hb = time.time()
            await asyncio.sleep(2)
        for name in ids:   # say goodbye so they disappear cleanly
            await ws.send(json.dumps({"topic": TOPIC, "event": "broadcast", "ref": nxt(),
                "payload": {"type": "broadcast", "event": "bye", "payload": {"id": ids[name]}}}))

async def forever():
    end = time.time() + MINUTES * 60
    while time.time() < end:          # Realtime sockets drop now and then: reconnect
        try:
            await main()
            return
        except Exception as e:
            print("reconnect:", type(e).__name__, e, flush=True)
            await asyncio.sleep(3)

asyncio.run(forever())
