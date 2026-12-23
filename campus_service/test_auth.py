import http.client
import json
import tempfile
import threading
import unittest
from pathlib import Path

from server import make_server


class ServiceFixture(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.directory_name = directory.name
        self.inbox = {}
        self.now = 1000000
        self.server = make_server(Path(directory.name) / "lists.db", self.receive, lambda: self.now, port=0)
        self.addCleanup(self.server.server_close)
        threading.Thread(target=self.server.serve_forever, args=(0.01,), daemon=True).start()
        self.addCleanup(self.server.shutdown)

    def receive(self, email, code):
        self.inbox[email] = code

    def post(self, route, token=None, status=200, **data):
        client = http.client.HTTPConnection(*self.server.server_address, timeout=5)
        try:
            headers = {"Content-Type": "application/json"}
            if token:
                headers["Authorization"] = "Bearer " + token
            client.request("POST", "/v1/" + route, json.dumps(data), headers)
            response = client.getresponse()
            body = json.load(response)
            self.assertEqual(status, response.status, body)
            return body
        finally:
            client.close()

    def login(self, email):
        self.assertEqual({}, self.post("auth/code", email=email))
        return self.post("auth/login", email=email, code=self.inbox[email])


class ServiceTest(ServiceFixture):
    def test_verified_email_recovers_author_without_becoming_signature(self):
        session = self.login("alice@example.org")
        self.assertNotIn("alice", str(session))
        author = self.post("auth/rename", session["token"], nickname="一食堂常客")
        self.assertEqual({"id": session["id"], "nickname": "一食堂常客"}, author)
        self.now += 61
        other = self.login("alice@example.org")
        self.assertEqual(author, self.post("auth/me", other["token"]))

    def test_guest_other_account_and_logged_out_sessions_cannot_edit_author(self):
        alice = self.login("alice@example.org")
        bob = self.login("bob@example.org")
        self.post("auth/me", status=401)
        self.post("auth/rename", status=401, id=alice["id"], nickname="访客")
        self.post("auth/rename", bob["token"], id=alice["id"], nickname="作者乙")
        self.assertEqual(alice["nickname"], self.post("auth/me", alice["token"])["nickname"])
        self.post("auth/rename", bob["token"], status=400, nickname="bob@example.org")
        self.post("auth/logout", alice["token"])
        self.post("auth/me", alice["token"], status=401)
        self.assertEqual("作者乙", self.post("auth/me", bob["token"])["nickname"])
        self.now += 31 * 86400
        self.post("auth/me", bob["token"], status=401)

    def test_failed_challenges_expire_and_can_be_retried(self):
        email = "alice@example.org"
        self.post("auth/code", email=email)
        self.post("auth/code", email=email, status=429)
        original = self.inbox[email]
        for _ in range(5):
            self.post("auth/login", email=email, code="wrong", status=400)
        self.post("auth/login", email=email, code=original, status=400)
        self.now += 61
        self.post("auth/code", email=email)
        self.now += 601
        self.post("auth/login", email=email, code=self.inbox[email], status=400)
        self.login(email)
        self.post("auth/login", email=email, code=self.inbox[email], status=400)

    def test_delivery_failure_allows_immediate_retry_and_invalidates_code(self):
        def failed(email, code):
            self.receive(email, code)
            raise OSError("SMTP offline")

        self.server.send_code = failed
        email = "alice@example.org"
        self.post("auth/code", status=503, email=email)
        self.post("auth/login", status=400, email=email, code=self.inbox[email])
        self.server.send_code = self.receive
        self.login(email)

    def test_invalid_addresses_are_rejected_before_delivery(self):
        for email in ("malformed", "one@example.org\nBcc: two@example.org", "a..b@example.org"):
            self.post("auth/code", email=email, status=400)
        self.assertEqual({}, self.inbox)
