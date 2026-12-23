"""Aggregate APK download counts from the Nginx access log for the admin console.

The collector runs as a small root timer on the host because the container log
is root-only; the admin API only reads the compact JSON summary that the
collector writes into /var/lib/jinchi.
"""
import argparse
import hashlib
import json
import os
import re
import subprocess
import tempfile
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

DEFAULT_STATS_PATH = Path("/var/lib/jinchi/apk-downloads.json")
DEFAULT_STATE_PATH = Path("/var/lib/jinchi/apk-downloads-state.json")
DEFAULT_APK_DIR = Path("/root/MoodCopilot/nginx/conf.d/choconote-sites/site/apk")
DEFAULT_CONTAINER = "moodcopilot-icp-shell"
LEGACY_WEB_SESSION_SECONDS = 900
STATE_VERSION = 4
LOCAL_TZ = timezone(timedelta(hours=8))
AUTOMATION_UA_MARKERS = ("curl/", "go-http-client/", "python-requests/", "wget/", "powershell/")
EXCLUDED_UA_MARKERS = ("25067pye3c", "hma-al00")

_APK_PATH = re.compile(r"^/apk/jinchi-v([0-9]+\.[0-9]+\.[0-9]+)\.apk$")
_DATE = re.compile(r"^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
_COMBINED = re.compile(
    r'^(?P<ip>\S+) \S+ \S+ \[(?P<time>[^\]]+)\] "(?P<request>[^"]*)" '
    r'(?P<status>\d{3}) (?P<bytes>\d+|-) "(?P<referer>[^"]*)" "(?P<ua>[^"]*)"'
)


def _version_key(version):
    return tuple(int(part) for part in version.split("."))


def _empty_totals():
    return {"total": 0, "web": 0, "app": 0}


def admin_view(path=DEFAULT_STATS_PATH):
    """Return a small, validated summary for the protected admin console."""
    empty = {"available": False, "updatedAt": None, "totals": _empty_totals(), "versions": [], "dates": []}
    try:
        raw = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError, TypeError):
        return empty
    if not isinstance(raw, dict):
        return empty
    entries = []
    daily = {}
    for item in raw.get("versions", []):
        if not isinstance(item, dict) or not isinstance(item.get("version"), str):
            continue
        if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", item["version"]):
            continue
        web = item.get("web")
        app = item.get("app")
        if type(web) is not int or type(app) is not int or web < 0 or app < 0:
            continue
        days = []
        for day in item.get("dates", []):
            if not isinstance(day, dict) or not isinstance(day.get("date"), str):
                continue
            if not _DATE.fullmatch(day["date"]):
                continue
            day_web = day.get("web")
            day_app = day.get("app")
            if type(day_web) is not int or type(day_app) is not int or day_web < 0 or day_app < 0:
                continue
            if not day_web and not day_app:
                continue
            days.append({"date": day["date"], "web": day_web, "app": day_app, "total": day_web + day_app})
            bucket = daily.setdefault(day["date"], {"web": 0, "app": 0})
            bucket["web"] += day_web
            bucket["app"] += day_app
        days.sort(key=lambda day: day["date"], reverse=True)
        entries.append({
            "version": item["version"], "web": web, "app": app, "total": web + app, "dates": days,
        })
    entries.sort(key=lambda item: _version_key(item["version"]), reverse=True)
    dates = [
        {"date": date, "web": counts["web"], "app": counts["app"], "total": counts["web"] + counts["app"]}
        for date, counts in sorted(daily.items(), key=lambda pair: pair[0], reverse=True)
    ]
    totals = {
        "total": sum(item["total"] for item in entries),
        "web": sum(item["web"] for item in entries),
        "app": sum(item["app"] for item in entries),
    }
    updated = raw.get("updatedAt")
    return {
        "available": bool(entries),
        "updatedAt": updated if type(updated) is int else None,
        "totals": totals,
        "versions": entries,
        "dates": dates,
    }


def _parse_combined(line):
    match = _COMBINED.match(line)
    if not match:
        return None
    parsed = match.groupdict()
    parsed["status"] = int(parsed["status"])
    parsed["bytes"] = int(parsed["bytes"]) if parsed["bytes"].isdigit() else 0
    try:
        parsed["epoch"] = int(datetime.strptime(parsed["time"], "%d/%b/%Y:%H:%M:%S %z").timestamp())
    except ValueError:
        parsed["epoch"] = 0
    return parsed


def _classify(entry, excluded_ua_markers=EXCLUDED_UA_MARKERS):
    request = entry["request"].split(" ", 2)
    if len(request) < 2 or request[0] != "GET":
        return None
    target = urlsplit(request[1])
    match = _APK_PATH.match(target.path)
    if not match or entry["status"] not in (200, 206) or entry["bytes"] <= 0:
        return None
    version = match.group(1)
    query = parse_qs(target.query, keep_blank_values=False)
    src = (query.get("src") or [""])[0].strip().lower()
    did = (query.get("did") or [""])[0].strip()
    if len(did) > 80:
        return None
    ua = entry["ua"].strip()
    ua_lower = ua.lower()
    excluded = AUTOMATION_UA_MARKERS + tuple(marker.lower() for marker in excluded_ua_markers)
    if not ua or any(marker in ua_lower for marker in excluded):
        return None
    is_dalvik = ua.startswith("Dalvik/")
    is_browser = "mozilla/" in ua_lower or "applewebkit" in ua_lower
    if src in ("web", "app"):
        source = src
    elif is_dalvik:
        source = "app"
    elif is_browser:
        source = "web"
    else:
        return None
    return version, source, did, ua


def _load_json(path, fallback):
    try:
        value = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError, TypeError):
        return fallback
    return value if isinstance(value, dict) else fallback


def _atomic_write(path, payload, mode=0o644):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=path.name + ".", dir=str(path.parent))
    try:
        os.chmod(tmp_name, mode)
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            json.dump(payload, handle, ensure_ascii=False, separators=(",", ":"))
        os.replace(tmp_name, path)
    except Exception:
        try:
            os.unlink(tmp_name)
        except OSError:
            pass
        raise


def _apk_sizes(apk_dir):
    sizes = {}
    directory = Path(apk_dir) if apk_dir else None
    if not directory or not directory.is_dir():
        return sizes
    for item in directory.glob("jinchi-v*.apk"):
        match = re.fullmatch(r"jinchi-v([0-9]+\.[0-9]+\.[0-9]+)\.apk", item.name)
        if match:
            try:
                sizes[match.group(1)] = item.stat().st_size
            except OSError:
                pass
    return sizes


class DownloadCollector:
    def __init__(self, log_path, state_path, output_path, apk_dir=None, clock=time.time,
                 excluded_ua_markers=EXCLUDED_UA_MARKERS):
        self.log_path = Path(log_path)
        self.state_path = Path(state_path)
        self.output_path = Path(output_path)
        self.apk_sizes = _apk_sizes(apk_dir)
        self.clock = clock
        self.excluded_ua_markers = tuple(excluded_ua_markers)

    def _new_state(self):
        return {
            "stateVersion": STATE_VERSION,
            "logPath": "",
            "logInode": None,
            "offset": 0,
            "versions": {},
            "seenWebDids": [],
            "seenWebSessions": [],
        }

    def _summary(self, state):
        versions = []
        daily = {}
        for version, counts in state["versions"].items():
            if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
                continue
            web = int(counts.get("web", 0))
            app = int(counts.get("app", 0))
            if not web and not app:
                continue
            days = []
            for date, day_counts in (counts.get("days") or {}).items():
                if not _DATE.fullmatch(date):
                    continue
                day_web = int(day_counts.get("web", 0))
                day_app = int(day_counts.get("app", 0))
                if not day_web and not day_app:
                    continue
                days.append({"date": date, "web": day_web, "app": day_app, "total": day_web + day_app})
                bucket = daily.setdefault(date, {"web": 0, "app": 0})
                bucket["web"] += day_web
                bucket["app"] += day_app
            days.sort(key=lambda day: day["date"], reverse=True)
            versions.append({"version": version, "web": web, "app": app, "total": web + app, "dates": days})
        versions.sort(key=lambda item: _version_key(item["version"]), reverse=True)
        dates = [
            {"date": date, "web": counts["web"], "app": counts["app"], "total": counts["web"] + counts["app"]}
            for date, counts in sorted(daily.items(), key=lambda pair: pair[0], reverse=True)
        ]
        return {
            "updatedAt": int(self.clock()),
            "totals": {
                "total": sum(item["total"] for item in versions),
                "web": sum(item["web"] for item in versions),
                "app": sum(item["app"] for item in versions),
            },
            "versions": versions,
            "dates": dates,
        }

    def _bump(self, counts, date, source):
        counts[source] = int(counts.get(source, 0)) + 1
        days = counts.setdefault("days", {})
        day = days.setdefault(date, {"web": 0, "app": 0})
        day[source] = int(day.get(source, 0)) + 1

    def _record(self, state, entry, seen_dids, seen_sessions):
        classified = _classify(entry, self.excluded_ua_markers)
        if not classified:
            return False
        version, source, did, ua = classified
        counts = state["versions"].setdefault(version, {"web": 0, "app": 0, "days": {}})
        date = datetime.fromtimestamp(entry["epoch"], LOCAL_TZ).strftime("%Y-%m-%d")
        if source == "app":
            expected = self.apk_sizes.get(version)
            if expected is not None and entry["bytes"] != expected:
                return False
            if expected is None and (entry["status"] != 200 or entry["bytes"] < 5_000_000):
                return False
            self._bump(counts, date, "app")
            return True
        if did:
            key = f"{version}:{did}"
            if key in seen_dids:
                return False
            seen_dids.add(key)
            state["seenWebDids"].append(key)
            self._bump(counts, date, "web")
            return True
        ua_hash = hashlib.sha256(ua.encode("utf-8")).hexdigest()[:12]
        bucket = entry["epoch"] // LEGACY_WEB_SESSION_SECONDS
        key = f"{version}:{ua_hash}:{bucket}"
        if key in seen_sessions:
            return False
        seen_sessions.add(key)
        state["seenWebSessions"].append(key)
        self._bump(counts, date, "web")
        return True

    def update(self):
        try:
            info = self.log_path.stat()
        except OSError:
            return False
        state = _load_json(self.state_path, self._new_state())
        if state.get("stateVersion") != STATE_VERSION:
            state = self._new_state()
        if not isinstance(state.get("versions"), dict):
            state["versions"] = {}
        if not isinstance(state.get("seenWebDids"), list):
            state["seenWebDids"] = []
        if not isinstance(state.get("seenWebSessions"), list):
            state["seenWebSessions"] = []
        previous_path = state.get("logPath")
        previous_inode = state.get("logInode")
        offset = state.get("offset") if type(state.get("offset")) is int else 0
        reset_log = previous_path != str(self.log_path) or previous_inode != info.st_ino
        if reset_log or info.st_size < offset:
            offset = 0
        seen_dids = set(state["seenWebDids"])
        seen_sessions = set(state["seenWebSessions"])
        changed = reset_log or offset != state.get("offset")
        processed = 0
        with self.log_path.open("rb") as handle:
            handle.seek(offset)
            while True:
                position = handle.tell()
                raw = handle.readline()
                if not raw:
                    break
                if not raw.endswith(b"\n"):
                    handle.seek(position)
                    break
                offset = handle.tell()
                processed += 1
                if b"/apk/jinchi-" not in raw:
                    continue
                text = raw.decode("utf-8", "replace")
                try:
                    wrapper = json.loads(text)
                    line = wrapper.get("log", "") if isinstance(wrapper, dict) else ""
                except ValueError:
                    line = text
                entry = _parse_combined(line.strip())
                if entry and self._record(state, entry, seen_dids, seen_sessions):
                    changed = True
        if processed:
            changed = True
        if not changed:
            return False
        state["logPath"] = str(self.log_path)
        state["logInode"] = info.st_ino
        state["offset"] = offset
        _atomic_write(self.state_path, state, mode=0o600)
        _atomic_write(self.output_path, self._summary(state), mode=0o644)
        return True


def discover_log_path(container=DEFAULT_CONTAINER):
    result = subprocess.run(
        ["docker", "inspect", container, "--format", "{{.LogPath}}"],
        check=True, capture_output=True, text=True, timeout=15,
    )
    value = result.stdout.strip()
    if not value:
        raise RuntimeError("empty docker log path")
    return Path(value)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--container", default=DEFAULT_CONTAINER)
    parser.add_argument("--log-path", default="")
    parser.add_argument("--state", default=str(DEFAULT_STATE_PATH))
    parser.add_argument("--output", default=str(DEFAULT_STATS_PATH))
    parser.add_argument("--apk-dir", default=str(DEFAULT_APK_DIR))
    parser.add_argument("--exclude-ua", action="append", default=None,
                        help="UA substring to exclude (repeatable; defaults to backup phone HMA-AL00)")
    args = parser.parse_args()
    log_path = Path(args.log_path) if args.log_path else discover_log_path(args.container)
    markers = tuple(args.exclude_ua) if args.exclude_ua else EXCLUDED_UA_MARKERS
    DownloadCollector(log_path, args.state, args.output, args.apk_dir,
                      excluded_ua_markers=markers).update()


if __name__ == "__main__":
    main()