"""Campus list API. Run behind an HTTPS reverse proxy on the same host."""
import publication
import work_reports
import catalog
import private_shares
import share_overview
import downloads
import import_counts
import reports
import share_reports
import restrictions
import feedback
import locations
import os
from publication import ApiError, check
import hashlib
import hmac
import json
import re
import secrets
import sqlite3
import time
from contextlib import closing
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SCHEMA = """
CREATE TABLE IF NOT EXISTS authors (
    id TEXT PRIMARY KEY, email TEXT NOT NULL UNIQUE, nickname TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS sessions (
    digest TEXT PRIMARY KEY, author_id TEXT NOT NULL REFERENCES authors, expires INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS codes (
    email TEXT PRIMARY KEY, digest BLOB NOT NULL, sent INTEGER NOT NULL, attempts INTEGER NOT NULL
);
"""


def token_hash(token):
    return hashlib.sha256(token.encode()).hexdigest()


class Request:
    def __init__(self, server, db, token, client_ip=""):
        self.client_ip = client_ip
        self.server = server
        self.db = db
        self.has_token = bool(token)
        self.token = token_hash(token)
        self.now = int(server.clock())
        self.outbox = []

    def author(self):
        row = self.db.execute(
            "SELECT id, nickname FROM authors JOIN sessions ON id=author_id "
            "WHERE digest=? AND expires>?", (self.token, self.now)
        ).fetchone()
        if not row:
            raise ApiError(401, "login_required")
        return dict(row)

    def dispatch(self, route, data):
        if route in ("auth/code", "auth/login"):
            email = data["email"].strip().lower()
            if len(email) > 254 or not re.fullmatch(
                r"[a-z0-9_+-]+(?:\.[a-z0-9_+-]+)*@(?:[a-z0-9-]+\.)+[a-z]{2,63}", email
            ):
                raise ApiError(400, "invalid_email")

            def digest(code):
                return hmac.digest(self.server.code_key, f"{email}:{code}".encode(), "sha256")

            row = self.db.execute("SELECT * FROM codes WHERE email=?", (email,)).fetchone()
            if route == "auth/code":
                if row and row["sent"] > self.now - 60:
                    raise ApiError(429, "wait")
                code = f"{secrets.randbelow(1000000):06d}"
                self.db.execute("DELETE FROM codes WHERE sent<=?", (self.now - 600,))
                self.db.execute("DELETE FROM sessions WHERE expires<=?", (self.now,))
                self.db.execute("INSERT OR REPLACE INTO codes VALUES (?,?,?,0)", (email, digest(code), self.now))
                self.db.commit()  # Release the writer lock before contacting SMTP.
                try:
                    self.server.send_code(email, code)
                except OSError:
                    self.db.execute("DELETE FROM codes WHERE email=? AND digest=?", (email, digest(code)))
                    self.db.commit()
                    raise
                return {}

            if not row or row["sent"] <= self.now - 600 or row["attempts"] >= 5:
                raise ApiError(400, "invalid_code")
            if not hmac.compare_digest(row["digest"], digest(data["code"])):
                self.db.execute("UPDATE codes SET attempts=attempts+1 WHERE email=?", (email,))
                self.db.commit()
                raise ApiError(400, "invalid_code")
            self.db.execute("DELETE FROM codes WHERE email=?", (email,))
            author_id = secrets.token_hex(16)
            self.db.execute(
                "INSERT INTO authors VALUES (?,?,?) ON CONFLICT(email) DO NOTHING",
                (author_id, email, "同学" + author_id[:5])
            )
            author = self.db.execute("SELECT id,nickname FROM authors WHERE email=?", (email,)).fetchone()
            token = secrets.token_urlsafe(32)
            self.db.execute("INSERT INTO sessions VALUES (?,?,?)",
                            (token_hash(token), author["id"], self.now + 30 * 86400))
            return dict(author, token=token)

        if route == "work-reports/submit":
            return work_reports.submit(self.db, data, self.now, self.client_ip)
        if route.startswith("admin/"):
            if not self.server.admin_token or not hmac.compare_digest(
                self.token, token_hash(self.server.admin_token)
            ):
                raise ApiError(403, "admin_required")
            if route in ("admin/authors/ban", "admin/authors/unban"):
                return publication.set_ban(self.db, data, self.now, route == "admin/authors/ban")
            if route == "admin/authors/bans":
                return publication.bans(self.db)
            if route == "admin/work-reports":
                return work_reports.list_admin(self.db, data)
            if route == "admin/work-reports/handle":
                return work_reports.handle(self.db, data, self.now)
            if route == "admin/works":
                rows = self.db.execute("""
                    SELECT w.*, b.reason AS ban_reason FROM works w
                    LEFT JOIN author_bans b ON w.author_id=b.author_id ORDER BY w.updated DESC, w.rowid DESC
                """)
                return {"works": [publication.work(row, admin=True, db=self.db) for row in rows]}
            if route == "admin/location-suggestions":
                return locations.admin_list(self.db, data)
            if route == "admin/location-suggestions/review":
                return locations.admin_review(self.db, data, self.now)
            if route == "admin/review":
                return publication.review(self.db, data, self.now)
            if route == "admin/contact-usages":
                return publication.contact_usages(self.db, data)
            if route == "admin/contact-restrictions":
                return restrictions.admin_list(self.db, data)
            if route == "admin/contact-appeals/review":
                return restrictions.review_appeal(self.db, data, self.now, self.outbox)
            if route in ("admin/share-reports", "admin/share-reports/review"):
                return share_reports.handle(self.db, route, data, self.now)
            if route == "admin/reports":
                return reports.list_admin(self.db, data)
            if route == "admin/reports/review":
                return reports.review(self.db, data, self.now, self.outbox)
            if route == "admin/download-stats":
                check(data == {})
                return downloads.admin_view(self.server.download_stats_path)
        if route == "shares/import":
            return import_counts.record_share(self.db, data, self.now)
        if route == "shares/count":
            code = share_reports.owner(self.db, data, self.now)
            total = self.db.execute("SELECT COUNT(*) FROM share_import_counts WHERE code=?", (code,)).fetchone()[0]
            return dict(importCount=total)
        if route == "shares/notices":
            return private_shares.check_receipts(self.db, data)
        if route in ("shares/report", "shares/appeal", "shares/decisions"):
            return share_reports.handle(self.db, route, data, self.now)
        if route in {"shares/private", "shares/revoke", "shares/preview", "shares/deliver"}:
            return private_shares.handle(self.db, route, data, self.now)
        if route == "shares/overview":
            return share_overview.handle(self.db, data, self.now)
        if route in {"shares/public", "shares/selection", "shares/opinions"} and "installation" in data:
            return private_shares.forward(self.db, route, data, self.now)
        if route == "shares/opinions":
            return catalog.opinion_code(self.db, data)
        if route == "shares/selection":
            return catalog.public_selection_code(self.db, data, self.now)
        if route == "shares/public":
            return catalog.public_shop_code(self.db, data)
        if route == "shares/resolve":
            return catalog.resolve_shop_code(self.db, data)
        if route == "catalog":
            return catalog.catalog(self.db, data)
        if route == "catalog/author":
            return catalog.public_author(self.db, data)
        if route == "auth/profile":
            return catalog.author_profile(self.db, self.author()["id"], data)
        if route == "catalog/aggregations":
            return catalog.aggregate(self.db, data)
        if route == "catalog/select":
            return catalog.select(self.db, data, self.now)
        if route == "catalog/deliver":
            return catalog.deliver(self.db, data, self.now)
        if route == "catalog/notices":
            return catalog.notices(self.db, data)
        if route == "catalog/import":
            return import_counts.record(self.db, data, self.now)
        if route == "reports/submit":
            return reports.submit(self.db, data, self.now)
        if route == "feedback/submit":
            return feedback.submit(self.db, data, self.now, self.outbox)
        if route == "reports/status":
            return reports.status(self.db, data, self.has_token, self.token)
        if route == "reports/supplement":
            return reports.supplement(self.db, data, self.has_token, self.token, self.now)
        if route == "works/mine":
            return {"works": publication.mine(self.db, self.author()["id"])}
        if route == "locations/suggest":
            return locations.suggest(self.db, self.author()["id"], data, self.now)
        if route == "locations/mine":
            return locations.mine(self.db, self.author()["id"])
        if route == "works/versions":
            return publication.versions(self.db, self.author()["id"], data)
        if route == "works/takedown":
            return publication.takedown(self.db, self.author()["id"], data, self.now)
        if route == "works/version":
            return publication.version(self.db, self.author()["id"], data)
        if route == "works/submit":
            return publication.submit(self.db, self.author()["id"], data, self.now)
        if route == "works/contact-restrictions":
            return restrictions.author_list(self.db, self.author()["id"])
        if route == "works/contact-appeals":
            return restrictions.submit_appeal(self.db, self.author()["id"], data, self.now)
        if route == "works/notifications":
            author = self.author()
            if "enabled" in data:
                return restrictions.set_notifications(self.db, author["id"], data)
            check(data == {})
            return restrictions.get_notifications(self.db, author["id"])
        if route == "works/feedback":
            owner = self.author()["id"]
            check(data == {})
            return {"feedback": feedback.author_list(self.db, owner)}
        if route == "works/feedback/handle":
            owner = self.author()["id"]
            return feedback.handle(self.db, owner, data, self.now)
        if route == "auth/me":
            return self.author()
        if route == "auth/logout":
            self.db.execute("DELETE FROM sessions WHERE digest=?", (self.token,))
            return {}
        if route == "auth/rename":
            author = self.author()
            nickname = data["nickname"].strip()
            if not re.fullmatch(r"[\w· -]{1,24}", nickname) or re.search(r"\d{6}", nickname):
                raise ApiError(400, "invalid_nickname")
            self.db.execute("UPDATE authors SET nickname=? WHERE id=?", (nickname, author["id"]))
            return self.author()
        raise ApiError(404, "not_found")


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass  # Request paths can contain sensitive user input.

    def do_POST(self):
        try:
            size = int(self.headers["Content-Length"] or 0)
            limit = (
                1024 * 1024
                if self.path in (
                    "/v1/works/submit",
                    "/v1/shares/private",
                    "/v1/catalog/select",
                    "/v1/catalog/deliver",
                    "/v1/catalog/notices",
                    "/v1/admin/review",
                    "/v1/reports/submit",
                    "/v1/reports/supplement",
                    "/v1/admin/reports/review",
                )
                else 4096
            )
            if not self.path.startswith("/v1/") or not 0 < size <= limit:
                raise ApiError(400, "invalid_request")
            data = json.loads(self.rfile.read(size))
            if not isinstance(data, dict):
                raise ApiError(400, "invalid_request")
            authorization = self.headers.get("Authorization", "")
            token = authorization[7:] if authorization.startswith("Bearer ") else ""
            with closing(sqlite3.connect(self.server.database)) as db, db:
                db.row_factory = sqlite3.Row
                db.execute("PRAGMA foreign_keys=ON")
                db.execute("BEGIN IMMEDIATE")
                if self.path == "/v1/shares/private":
                    private_shares.cleanup(db, int(self.server.clock()))
                request = Request(self.server, db, token, self.client_address[0])
                body = request.dispatch(self.path[4:], data)
            for to, subject, content in request.outbox:
                try:
                    self.server.send_mail(to, subject, content)
                except OSError:
                    pass  # 通知失败不回滚已保存的审核/停用结果。
            status = 200
        except ApiError as exc:
            status, body = exc.status, {"error": exc.reason}
            if exc.field:
                body["field"] = exc.field
            if exc.detail:
                body["detail"] = exc.detail
        except (KeyError, ValueError, TypeError, AttributeError):
            status, body = 400, {"error": "invalid_request"}
        except (sqlite3.Error, OSError):
            status, body = 503, {"error": "unavailable"}
        raw = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)


class _CampusHTTPServer(ThreadingHTTPServer):
    request_queue_size = 128
    next_cleanup = 0

    def service_actions(self):
        now = int(self.clock())
        if now >= self.next_cleanup:
            self.next_cleanup = now + 60
            try:
                with closing(sqlite3.connect(self.database, timeout=0.1)) as db, db:
                    db.execute("PRAGMA foreign_keys=ON")
                    private_shares.cleanup(db, now)
            except sqlite3.OperationalError:
                self.next_cleanup = now + 5


def make_server(database, send_code, clock=time.time, port=8787, host="127.0.0.1",
                download_stats_path=downloads.DEFAULT_STATS_PATH):
    with closing(sqlite3.connect(database)) as db:
        db.executescript(
            SCHEMA + publication.SCHEMA + import_counts.SCHEMA + reports.SCHEMA
            + restrictions.SCHEMA + catalog.SCHEMA + feedback.SCHEMA + private_shares.SCHEMA + share_reports.SCHEMA
            + locations.SCHEMA + work_reports.SCHEMA
        )
        db.row_factory = sqlite3.Row
        with db:
            db.execute("BEGIN IMMEDIATE")
            publication.migrate_pending(db, int(clock()))
    server = _CampusHTTPServer((host, port), Handler)
    server.database = database
    server.download_stats_path = download_stats_path
    server.admin_token = ""
    server.clock = clock
    server.send_code = send_code
    server.send_mail = send_mail
    server.code_key = secrets.token_bytes(32)
    return server


def _send_email(to, subject, body):
    import os
    import smtplib
    import ssl
    from email.message import EmailMessage

    env = os.environ
    if not all(env.get(name) for name in ("SMTP_HOST", "SMTP_SENDER", "SMTP_USER", "SMTP_PASSWORD")):
        raise OSError("SMTP disabled")
    message = EmailMessage()
    message["Subject"] = subject
    message["From"] = env["SMTP_SENDER"]
    message["To"] = to
    message.set_content(body)
    with smtplib.SMTP_SSL(env["SMTP_HOST"], int(env.get("SMTP_PORT", "465")),
                          timeout=8, context=ssl.create_default_context()) as smtp:
        smtp.login(env["SMTP_USER"], env["SMTP_PASSWORD"])
        smtp.send_message(message)


def send_mail(to, subject, body):
    _send_email(to, subject, body)


def send_code(email, code):
    _send_email(email, "今吃 · 食单作者登录验证码",
                f"你的验证码是 {code}，10 分钟内有效。请勿转发。如非本人操作，请忽略。")


if __name__ == "__main__":
    import argparse
    from pathlib import Path

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--database", default=Path(__file__).with_name("campus.sqlite3"))
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--download-stats", default=os.environ.get("JINCHI_DOWNLOAD_STATS", str(downloads.DEFAULT_STATS_PATH)))
    args = parser.parse_args()
    with make_server(args.database, send_code, port=args.port, host=args.host,
                     download_stats_path=args.download_stats) as api:
        api.admin_token = os.environ.get("CAMPUS_ADMIN_TOKEN", "")
        api.serve_forever()
