"""Writes the made-up sample data. Run from anywhere: python3 sample-data/generate.py"""
import json
import math
import random
from pathlib import Path

ROOT = Path(__file__).parent


def save(path, data):
    (ROOT / path).write_text(json.dumps(data, indent=2) + "\n")


def obj(required, **properties):
    return {"type": "object", "additionalProperties": False, "required": required or list(properties), "properties": properties}


def schema(name, definition):
    save(f"schemas/{name}.schema.json", {"$schema": "https://json-schema.org/draft/2020-12/schema", "title": name, **definition})


# ---- Formats from docs/shared-contracts.md ----
version = {"const": 1}


def ident(prefix):
    return {"type": "string", "pattern": f"^{prefix}_[a-z0-9_]+$"}


time = {"type": "string", "format": "date-time", "pattern": "Z$"}
number = {"type": "number"}
positive = {"type": "number", "exclusiveMinimum": 0}
unit = {"type": "number", "minimum": 0, "maximum": 1}
text = {"type": "string", "minLength": 1}
point = {"type": "array", "prefixItems": [number, number], "items": False, "minItems": 2}
polygon = {"type": "array", "items": point, "minItems": 3}
nullable = lambda s: {"anyOf": [s, {"type": "null"}]}

schema("device", obj(None, version=version, deviceId=ident("dev"), householdId=ident("home"), name=text,
                     role={"enum": ["camera", "vibration", "viewer"]},
                     status={"enum": ["online", "offline", "overheated"]}, lastSeenAt=time))
# A phone that can't read a value sends null, which means unknown.
schema("health-report", obj(
    ["version", "deviceId", "at", "batteryPercent", "charging", "batteryTemperature", "freeStorageGb", "recording"],
    version=version, deviceId=ident("dev"), at=time,
    batteryPercent=nullable({"type": "integer", "minimum": 0, "maximum": 100}),
    charging={"type": "boolean"}, batteryTemperature=nullable(number),
    freeStorageGb={"type": "number", "minimum": 0}, recording={"type": "boolean"},
    healthState={"enum": ["unknown", "normal", "warm", "hot", "too_hot"]}, stoppedForHeat={"type": "boolean"},
    detection={"enum": ["off", "on", "paused"]},
    horizontalFov={"type": "number", "exclusiveMinimum": 0, "exclusiveMaximum": 180},
    verticalFov={"type": "number", "exclusiveMinimum": 0, "exclusiveMaximum": 180}))
schema("house-plan", obj(
    None, version=version, householdId=ident("home"), wallHeight=positive,
    rooms={"type": "array", "minItems": 1, "items": obj(None, id=text, name=text, polygon=polygon)},
    openings={"type": "array", "items": obj(None, id=text, type={"enum": ["door", "window"]}, **{"from": point, "to": point},
                                             connects={"type": "array", "items": text, "minItems": 2, "maxItems": 2},
                                             openSeconds={"type": "number", "minimum": 0})},
    obstacles={"type": "array", "items": obj(None, id=text, polygon=polygon, height=positive)}))
schema("device-placement", obj(
    None, version=version, deviceId=ident("dev"), position=point, height=positive,
    yaw={"type": "number", "minimum": 0, "exclusiveMaximum": 360},
    pitch={"type": "number", "minimum": -90, "maximum": 90},
    horizontalFov={**positive, "maximum": 180}, verticalFov={**positive, "maximum": 180},
    rangeMetres=positive, openingId=nullable(text)))
schema("event", obj(
    ["version", "eventId", "householdId", "deviceId", "type", "startedAt", "endedAt", "confidence", "clipId"],
    notAPerson={"type": "boolean"}, batteryPercent={"type": "integer", "minimum": 0, "maximum": 100},
    version=version, eventId=ident("evt"), householdId=ident("home"), deviceId=ident("dev"),
                    type={"enum": ["person", "knock", "opened", "forced_entry", "tamper", "overheat", "offline", "low_battery"]},
                    startedAt=time, endedAt=nullable(time), confidence=unit, clipId=nullable(ident("clip")),
                    reportedBy=ident("dev"), quiet={"type": "boolean"},
                    reason={"enum": ["moved", "covered", "power_and_movement", "battery", "disappeared"]}))
schema("clip", obj(
    ["version", "clipId", "deviceId", "startedAt", "durationSeconds", "source", "uploadStatus", "expiresAt"],
    eventId=ident("evt"), sizeBytes={"type": "integer", "minimum": 1}, thumbBytes={"type": "integer", "minimum": 0},
    version=version, clipId=ident("clip"), deviceId=ident("dev"), startedAt=time,
                   durationSeconds=positive, source={"enum": ["person", "black_box"]},
                   uploadStatus={"enum": ["waiting", "uploading", "uploaded", "failed"]}, expiresAt=time,
                   uploadedBy=ident("dev"), encryption=obj(None, method={"enum": ["AES-256-GCM"]}, keyId=text)))
schema("person-position", obj(None, version=version, trackId=ident("track"), deviceId=ident("dev"), at=time,
                              position=nullable(point), roomId=text, confidence=unit))
schema("vibration-recording", obj(
    None, version=version, recordingId=ident("vib"), deviceId=ident("dev"),
    label={"enum": ["still", "knock", "door_opening", "hard_impact"]}, synthetic={"type": "boolean"},
    sampleRateHz=positive, samples={"type": "array", "minItems": 1, "items": {
        "type": "array", "prefixItems": [number, number, number], "items": False, "minItems": 3}}))


# ---- Made-up homes ----
def box(x1, y1, x2, y2):
    return [[x1, y1], [x2, y1], [x2, y2], [x1, y2]]


def room(i, name, *corners):
    return {"id": i, "name": name, "polygon": box(*corners)}


def opening(i, kind, start, end, a, b, seconds):
    return {"id": i, "type": kind, "from": start, "to": end, "connects": [a, b], "openSeconds": seconds}


def house(home, rooms, openings, obstacles):
    return {"version": 1, "householdId": home, "wallHeight": 2.5, "rooms": rooms, "openings": openings, "obstacles": obstacles}


save("houses/two-room.json", house(
    "home_01",
    [room("hall", "Hall", 0, 0, 4, 3), room("bedroom", "Bedroom", 4, 0, 8, 3)],
    [opening("front_door", "door", [0, 1], [0, 2], "outside", "hall", 10),
     opening("bedroom_door", "door", [4, 1], [4, 2], "hall", "bedroom", 2),
     opening("bedroom_window", "window", [8, 1], [8, 2], "outside", "bedroom", 30)],
    [{"id": "wardrobe", "polygon": box(7, 0, 8, 1), "height": 2.0}]))

save("houses/five-room.json", house(
    "home_02",
    [room("living", "Living room", 0, 0, 5, 4), room("kitchen", "Kitchen", 5, 0, 10, 4),
     room("hall", "Hall", 0, 4, 10, 5.5), room("bedroom", "Bedroom", 0, 5.5, 6, 9),
     room("bathroom", "Bathroom", 6, 5.5, 10, 9)],
    [opening("front_door", "door", [0, 4.25], [0, 5.25], "outside", "hall", 10),
     opening("back_door", "door", [10, 1], [10, 2], "outside", "kitchen", 10),
     opening("living_door", "door", [2, 4], [3, 4], "hall", "living", 2),
     opening("kitchen_door", "door", [7, 4], [8, 4], "hall", "kitchen", 2),
     opening("bedroom_door", "door", [2, 5.5], [3, 5.5], "hall", "bedroom", 2),
     opening("bathroom_door", "door", [7, 5.5], [8, 5.5], "hall", "bathroom", 2),
     opening("living_window", "window", [1, 0], [2.5, 0], "outside", "living", 30),
     opening("bedroom_window", "window", [2, 9], [3.5, 9], "outside", "bedroom", 30)],
    [{"id": "sofa", "polygon": box(0.2, 1, 1.2, 3), "height": 0.9},
     {"id": "fridge", "polygon": box(9.2, 3, 10, 4), "height": 1.8},
     {"id": "wardrobe", "polygon": box(0, 7.5, 0.6, 9), "height": 2.0}]))


# ---- Devices and placements ----
def device(i, home, name, role="camera", status="online", seen="2026-12-22T10:00:00Z"):
    return {"version": 1, "deviceId": i, "householdId": home, "name": name, "role": role, "status": status, "lastSeenAt": seen}


save("devices/devices.json", [
    device("dev_a1", "home_01", "Hallway phone"),
    device("dev_a2", "home_01", "Bedroom phone", status="overheated"),
    device("dev_a3", "home_01", "Front door sensor", role="vibration"),
    device("dev_b1", "home_02", "Hall phone"),
    device("dev_b2", "home_02", "Kitchen phone"),
    device("dev_b3", "home_02", "Living room phone", status="offline", seen="2026-12-22T07:12:00Z"),
    device("dev_b4", "home_02", "Back door sensor", role="vibration"),
])


def place(i, position, yaw, height=2.0, pitch=-20, opening_id=None):
    return {"version": 1, "deviceId": i, "position": position, "height": height, "yaw": yaw, "pitch": pitch,
            "horizontalFov": 65, "verticalFov": 50, "rangeMetres": 8, "openingId": opening_id}


# Good: cameras in corners, facing across the rooms. Poor: low, and facing into walls.
save("placements/two-room-good.json", [
    place("dev_a1", [3.8, 0.2], 140), place("dev_a2", [4.2, 2.8], 325),
    place("dev_a3", [0.05, 1.5], 0, height=1.2, pitch=0, opening_id="front_door")])
save("placements/two-room-poor.json", [
    place("dev_a1", [0.2, 0.2], 250, height=0.8), place("dev_a2", [7.8, 2.8], 45, height=0.8)])
save("placements/five-room-good.json", [
    place("dev_b1", [9.8, 4.2], 172), place("dev_b2", [5.2, 0.2], 40), place("dev_b3", [4.8, 0.2], 140),
    place("dev_b4", [9.95, 1.5], 180, height=1.2, pitch=0, opening_id="back_door")])
save("placements/five-room-poor.json", [
    place("dev_b1", [0.2, 4.2], 270, height=0.8), place("dev_b2", [9.8, 0.2], 0, height=0.8),
    place("dev_b3", [0.2, 0.2], 200, height=0.8)])


# ---- Health, events, clips, positions ----
def health(i, at, percent, charging, temperature, storage, recording):
    return {"version": 1, "deviceId": i, "at": at, "batteryPercent": percent, "charging": charging,
            "batteryTemperature": temperature, "freeStorageGb": storage, "recording": recording}


save("health/reports.json", [
    health("dev_a1", "2026-12-22T10:00:00Z", 82, True, 34.5, 11.2, True),
    health("dev_a2", "2026-12-22T10:00:00Z", 100, True, 47.8, 6.4, False),  # overheated
    health("dev_b1", "2026-12-22T10:00:00Z", 64, True, 33.0, 0.4, True),  # nearly full
    health("dev_b2", "2026-12-22T10:00:00Z", 11, False, 29.5, 20.1, True),  # low battery
    health("dev_b3", "2026-12-22T07:12:00Z", 3, False, 31.0, 8.0, True),  # last report before going offline
    health("dev_b4", "2026-12-22T10:00:00Z", None, True, None, 9.0, False),  # values the phone couldn't read
])
# Twenty minutes of reports for the five-room house: b2 overheats at 9 minutes, and b3 falls
# silent after 3 minutes and comes back at 16.
replay = []
for minute in range(21):
    for phone in ["dev_b1", "dev_b2", "dev_b3"]:
        if phone == "dev_b3" and 4 <= minute < 16:
            continue
        hot = phone == "dev_b2" and minute >= 9
        report = health(phone, f"2026-12-22T10:{minute:02d}:00Z", 80, True, 46.5 if hot else 33.0, 9.0, not hot)
        replay.append({**report, "healthState": "too_hot" if hot else "normal", "stoppedForHeat": hot})
save("health/replay.json", replay)
save("events/events.json", [
    {"version": 1, "eventId": "evt_001", "householdId": "home_01", "deviceId": "dev_a1", "type": "person",
     "startedAt": "2026-12-22T10:00:00Z", "endedAt": "2026-12-22T10:00:12Z", "confidence": 0.87, "clipId": "clip_001"},
    {"version": 1, "eventId": "evt_002", "householdId": "home_01", "deviceId": "dev_a3", "type": "knock",
     "startedAt": "2026-12-22T10:05:00Z", "endedAt": "2026-12-22T10:05:01Z", "confidence": 0.66, "clipId": None},
])
save("clips/clips.json", [
    {"version": 1, "clipId": "clip_001", "deviceId": "dev_a1", "startedAt": "2026-12-22T09:59:55Z",
     "durationSeconds": 22, "source": "person", "uploadStatus": "uploaded", "expiresAt": "2026-12-29T10:00:17Z"},
])

# One person walking from the front door to the bedroom. The bedroom phone only knows the room.
walk = [(0, "dev_a1", [0.3, 1.5], "hall"), (1, "dev_a1", [1.2, 1.5], "hall"), (2, "dev_a1", [2.4, 1.6], "hall"),
        (3, "dev_a1", [3.5, 1.5], "hall"), (5, "dev_a2", [4.8, 1.5], "bedroom"), (6, "dev_a2", None, "bedroom")]
save("positions/walk.json", [
    {"version": 1, "trackId": "track_17", "deviceId": d, "at": f"2026-12-22T10:00:{s:02d}Z",
     "position": p, "roomId": r, "confidence": 0.74} for s, d, p, r in walk])


# ---- Synthetic vibrations (not recorded on a phone) ----
def vibration(label, pulses):
    """pulses: (start seconds, peak m/s2, frequency Hz, decay seconds, axis)"""
    rng = random.Random(label)
    rate, samples = 100, []
    for n in range(500):
        t = n / rate
        xyz = [rng.gauss(0, 0.02) for _ in range(3)]
        for start, peak, hz, decay, axis in pulses:
            if t >= start:
                xyz[axis] += peak * math.exp(-(t - start) / decay) * math.cos(2 * math.pi * hz * (t - start))
        samples.append([round(v, 3) for v in xyz])
    name = label.replace("_", "-")
    (ROOT / f"vibrations/{name}.json").write_text(json.dumps(
        {"version": 1, "recordingId": f"vib_{label}", "deviceId": "dev_a3", "label": label, "synthetic": True,
         "sampleRateHz": rate, "samples": samples}, separators=(",", ":")) + "\n")


vibration("still", [])
vibration("knock", [(t, 3.0, 31, 0.03, 2) for t in (1.0, 1.35, 1.7)])
vibration("door_opening", [(1.0, 0.8, 4, 0.9, 0), (1.0, 0.4, 2, 1.2, 1)])
vibration("hard_impact", [(2.0, 18.0, 23, 0.15, 2), (2.0, 9.0, 17, 0.2, 0)])

# A format error and a broken reference, used to test that the validator says no.
save("broken/device.json", {"version": 1, "deviceId": "Alice's phone", "householdId": "home_01",
                            "name": "Broken", "role": "toaster", "status": "online", "lastSeenAt": "yesterday"})
