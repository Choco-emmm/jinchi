import json
import tempfile
import unittest
from pathlib import Path

from downloads import DownloadCollector, LEGACY_WEB_SESSION_SECONDS, admin_view
from test_auth import ServiceFixture

BROWSER = "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
DALVIK = "Dalvik/2.1.0 (Linux; U; Android 16)"


def nginx_line(path, status, size, ua, when="23/Dec/2026:07:44:44 +0000"):
    return (
        f'1.2.3.4 - - [{when}] "GET {path} HTTP/1.1" {status} {size} '
        f'"https://jinchi.choconote.cn/" "{ua}" "-"\n'
    )


def container_line(line):
    return json.dumps({"log": line, "stream": "stdout", "time": "2026-12-23T07:44:44Z"})


class DownloadStatsTest(ServiceFixture):
    def test_admin_download_stats_requires_token_and_returns_sorted_summary(self):
        summary = Path(self.directory_name) / "downloads.json"
        summary.write_text(json.dumps({
            "updatedAt": 123,
            "versions": [
                {"version": "1.0.2", "web": 1, "app": 2, "total": 3,
                 "dates": [{"date": "2026-12-21", "web": 1, "app": 2, "total": 3}]},
                {"version": "1.0.11", "web": 4, "app": 3, "total": 7,
                 "dates": [
                     {"date": "2026-12-22", "web": 1, "app": 1, "total": 2},
                     {"date": "2026-12-23", "web": 3, "app": 2, "total": 5},
                 ]},
            ],
        }), encoding="utf-8")
        self.server.download_stats_path = summary
        self.server.admin_token = "admin"

        self.post("admin/download-stats", status=403)
        result = self.post("admin/download-stats", "admin")
        self.assertEqual(123, result["updatedAt"])
        self.assertTrue(result["available"])
        self.assertEqual({"total": 10, "web": 5, "app": 5}, result["totals"])
        self.assertEqual(["1.0.11", "1.0.2"], [item["version"] for item in result["versions"]])
        self.assertEqual(7, result["versions"][0]["total"])
        self.assertEqual(["2026-12-23", "2026-12-22"],
                         [day["date"] for day in result["versions"][0]["dates"]])
        self.assertEqual([
            {"date": "2026-12-23", "web": 3, "app": 2, "total": 5},
            {"date": "2026-12-22", "web": 1, "app": 1, "total": 2},
            {"date": "2026-12-21", "web": 1, "app": 2, "total": 3},
        ], result["dates"])
        self.post("admin/download-stats", "admin", status=400, unexpected=True)

    def test_missing_or_corrupt_stats_file_degrades_gracefully(self):
        summary = Path(self.directory_name) / "missing.json"
        self.assertEqual({"available": False, "updatedAt": None,
                          "totals": {"total": 0, "web": 0, "app": 0}, "versions": [], "dates": []},
                         admin_view(summary))
        summary.write_text("{", encoding="utf-8")
        self.assertFalse(admin_view(summary)["available"])


class DownloadCollectorTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.apk_dir = self.root / "apk"
        self.apk_dir.mkdir()
        (self.apk_dir / "jinchi-v1.0.11.apk").write_bytes(b"x" * 1000)
        self.log = self.root / "container-json.log"
        self.state = self.root / "state.json"
        self.output = self.root / "stats.json"

    def collector(self):
        return DownloadCollector(self.log, self.state, self.output, self.apk_dir, clock=lambda: 2000000)

    def append(self, *lines, mode="a"):
        with self.log.open(mode, encoding="utf-8") as handle:
            handle.write("\n".join(container_line(line) for line in lines) + "\n")

    def summary(self):
        return json.loads(self.output.read_text(encoding="utf-8"))

    def test_classifies_sources_dedupes_ranges_and_ignores_bots_and_failures(self):
        self.append(
            nginx_line("/apk/jinchi-v1.0.11.apk?src=app", 200, 1000, DALVIK),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=app", 206, 400, DALVIK),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web&did=abc", 206, 400, BROWSER),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web&did=abc", 200, 600, BROWSER),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web&did=new", 404, 153, BROWSER),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web&did=new", 206, 500, BROWSER),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web", 200, 500, BROWSER, "23/Dec/2026:07:44:44 +0000"),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web", 206, 300, BROWSER, "23/Dec/2026:07:44:50 +0000"),
            nginx_line("/apk/jinchi-v1.0.11.apk", 200, 1000, DALVIK),
            nginx_line("/apk/jinchi-v1.0.11.apk", 200, 400, DALVIK),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web", 200, 1000, "Go-http-client/2.0"),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web", 200, 1000, "curl/8.22.0"),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web", 200, 1000,
                       "Mozilla/5.0 (Windows NT; Windows NT 10.0; zh-CN) WindowsPowerShell/5.1.26100.9818"),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web", 200, 1000,
                       "Mozilla/5.0 (Windows NT 10.0; zh-CN) PowerShell/7.6.4"),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=app", 200, 1000,
                       "Dalvik/2.1.0 (Linux; U; Android 10; HMA-AL00 Build/HUAWEIHMA-AL00)"),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web", 200, 1000,
                       "Mozilla/5.0 (Linux; Android 10; HMA-AL00) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=app", 200, 1000,
                       "Dalvik/2.1.0 (Linux; U; Android 16; 25067PYE3C Build/BP2A.250605.031.A3)"),
        )
        self.assertTrue(self.collector().update())
        self.assertEqual({
            "updatedAt": 2000000,
            "totals": {"total": 5, "web": 3, "app": 2},
            "versions": [{
                "version": "1.0.11", "web": 3, "app": 2, "total": 5,
                "dates": [{"date": "2026-12-23", "web": 3, "app": 2, "total": 5}],
            }],
            "dates": [{"date": "2026-12-23", "web": 3, "app": 2, "total": 5}],
        }, self.summary())

    def test_incremental_read_and_legacy_session_bucket(self):
        self.append(
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web", 200, 500, BROWSER, "23/Dec/2026:07:44:44 +0000"),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web", 206, 500, BROWSER, "23/Dec/2026:07:44:50 +0000"),
        )
        self.assertTrue(self.collector().update())
        self.assertEqual(1, self.summary()["totals"]["web"])
        self.assertFalse(self.collector().update())
        self.assertEqual(1, self.summary()["totals"]["web"])

        self.append(nginx_line(
            "/apk/jinchi-v1.0.11.apk?src=web", 206, 200, BROWSER,
            "23/Dec/2026:07:45:01 +0000",
        ))
        self.assertTrue(self.collector().update())
        self.assertEqual(2, self.summary()["totals"]["web"])
        self.assertEqual(LEGACY_WEB_SESSION_SECONDS, 900)

    def test_new_log_file_keeps_existing_totals(self):
        self.append(nginx_line("/apk/jinchi-v1.0.11.apk?src=web&did=one", 200, 1000, BROWSER))
        self.assertTrue(self.collector().update())
        self.assertEqual(1, self.summary()["totals"]["web"])
        old = self.log.with_name("old.log")
        self.log.rename(old)
        self.log = self.root / "container-json-2.log"
        self.append(nginx_line("/apk/jinchi-v1.0.11.apk?src=app", 200, 1000, DALVIK))
        self.assertTrue(self.collector().update())
        self.assertEqual({"total": 2, "web": 1, "app": 1}, self.summary()["totals"])

    def test_groups_daily_counts_in_utc_plus_eight(self):
        self.append(
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web&did=before",
                       200, 1000, BROWSER, "22/Dec/2026:15:59:59 +0000"),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=web&did=after",
                       200, 1000, BROWSER, "22/Dec/2026:16:00:00 +0000"),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=app",
                       200, 1000, DALVIK, "23/Dec/2026:15:59:59 +0000"),
        )
        self.assertTrue(self.collector().update())
        result = self.summary()
        self.assertEqual([
            {"date": "2026-12-23", "web": 1, "app": 1, "total": 2},
            {"date": "2026-12-22", "web": 1, "app": 0, "total": 1},
        ], result["dates"])
        self.assertEqual([
            {"date": "2026-12-23", "web": 1, "app": 1, "total": 2},
            {"date": "2026-12-22", "web": 1, "app": 0, "total": 1},
        ], result["versions"][0]["dates"])

    def test_excluded_ua_markers_are_configurable(self):
        self.append(
            nginx_line("/apk/jinchi-v1.0.11.apk?src=app", 200, 1000,
                       "Dalvik/2.1.0 (Linux; U; Android 16; 25067PYE3C Build/BP2A.250605.031.A3)"),
            nginx_line("/apk/jinchi-v1.0.11.apk?src=app", 200, 1000,
                       "Dalvik/2.1.0 (Linux; U; Android 10; HMA-AL00 Build/HUAWEIHMA-AL00)"),
        )
        collector = DownloadCollector(self.log, self.state, self.output, self.apk_dir,
                                      clock=lambda: 2000000, excluded_ua_markers=("25067PYE3C", "HMA-AL00"))
        self.assertTrue(collector.update())
        self.assertEqual({"total": 0, "web": 0, "app": 0}, self.summary()["totals"])
        self.log.unlink()
        self.append(
            nginx_line("/apk/jinchi-v1.0.11.apk?src=app", 200, 1000, DALVIK),
        )
        self.assertTrue(DownloadCollector(self.log, self.root / "state2.json",
                                          self.root / "stats2.json", self.apk_dir,
                                          clock=lambda: 2000000).update())
        self.assertEqual({"total": 1, "web": 0, "app": 1},
                         json.loads((self.root / "stats2.json").read_text(encoding="utf-8"))["totals"])

    def test_old_state_is_replayed_to_backfill_dates(self):
        self.append(nginx_line("/apk/jinchi-v1.0.11.apk?src=web&did=one", 200, 1000, BROWSER))
        self.state.write_text(json.dumps({
            "logPath": str(self.log), "logInode": self.log.stat().st_ino,
            "offset": self.log.stat().st_size, "versions": {},
            "seenWebDids": [], "seenWebSessions": [],
        }), encoding="utf-8")
        self.assertTrue(self.collector().update())
        self.assertEqual(1, self.summary()["totals"]["web"])
        self.assertEqual("2026-12-23", self.summary()["dates"][0]["date"])


if __name__ == "__main__":
    unittest.main()