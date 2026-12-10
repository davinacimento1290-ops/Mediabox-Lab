import os
import tempfile
import unittest

from flask import Flask
import terminal_pro


class TerminalProTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        os.environ["TERMINAL_DATABASE_URL"] = "sqlite:///" + os.path.join(self.temp.name, "test.db")
        os.environ.pop("DATABASE_URL", None)
        os.environ["MEDIABOX_TERMINAL_RUNNER_URL"] = ""
        os.environ["TERMINAL_RUNNER_SECRET"] = ""
        self.app = Flask(__name__)
        self.app.secret_key = "test-only-secret"
        self.app.config.update(TESTING=True)
        terminal_pro.register(self.app)
        self.client = self.app.test_client()
        bootstrap = self.client.get("/api/terminal/bootstrap")
        self.assertEqual(bootstrap.status_code, 200)
        self.csrf = bootstrap.get_json()["csrf"]

    def tearDown(self):
        self.temp.cleanup()
        for key in ("TERMINAL_DATABASE_URL", "MEDIABOX_TERMINAL_RUNNER_URL", "TERMINAL_RUNNER_SECRET"):
            os.environ.pop(key, None)

    def post_json(self, client, path, payload, csrf=None):
        return client.post(path, json=payload, headers={"X-CSRF-Token": csrf or self.csrf})

    def test_page_and_bootstrap(self):
        self.assertEqual(self.client.get("/terminal").status_code, 200)
        data = self.client.get("/api/terminal/bootstrap").get_json()
        self.assertTrue(data["csrf"])
        self.assertEqual(data["packages"], [])

    def test_save_and_read_file(self):
        saved = self.post_json(self.client, "/api/terminal/files", {
            "action": "save", "path": "main.py", "content": "print('hello')"
        })
        self.assertEqual(saved.status_code, 200)
        loaded = self.client.get("/api/terminal/files?path=main.py")
        self.assertEqual(loaded.status_code, 200)
        self.assertEqual(loaded.get_json()["content"], "print('hello')")

    def test_workspace_isolation(self):
        self.post_json(self.client, "/api/terminal/files", {
            "action": "save", "path": "secret.py", "content": "private"
        })
        other = self.app.test_client()
        self.assertEqual(other.get("/api/terminal/bootstrap").status_code, 200)
        listing = other.get("/api/terminal/files").get_json()["files"]
        self.assertEqual(listing, [])

    def test_csrf_is_required(self):
        response = self.client.post("/api/terminal/files", json={
            "action": "save", "path": "bad.py", "content": "x"
        })
        self.assertEqual(response.status_code, 403)

    def test_path_traversal_is_rejected(self):
        response = self.post_json(self.client, "/api/terminal/files", {
            "action": "save", "path": "../outside.py", "content": "x"
        })
        self.assertEqual(response.status_code, 400)

    def test_package_management(self):
        added = self.post_json(self.client, "/api/terminal/packages", {
            "action": "add", "name": "requests"
        })
        self.assertEqual(added.status_code, 200)
        self.assertEqual(added.get_json()["packages"], ["requests"])
        removed = self.post_json(self.client, "/api/terminal/packages", {
            "action": "remove", "name": "requests"
        })
        self.assertEqual(removed.get_json()["packages"], [])

    def test_runner_not_configured_fails_closed(self):
        self.post_json(self.client, "/api/terminal/files", {
            "action": "save", "path": "main.py", "content": "print(1)"
        })
        response = self.post_json(self.client, "/api/terminal/run", {"path": "main.py"})
        self.assertEqual(response.status_code, 503)


if __name__ == "__main__":
    unittest.main()
