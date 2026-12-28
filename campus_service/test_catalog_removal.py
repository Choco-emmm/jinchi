import sqlite3
import unittest

from catalog import removed_work_id


class RemovedWorkIdTests(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.executescript(
            """
            CREATE TABLE works(id TEXT PRIMARY KEY, status TEXT, version INTEGER);
            CREATE TABLE releases(work_id TEXT, version INTEGER);
            """
        )

    def seed(self, works, releases):
        self.db.executemany("INSERT INTO works VALUES (?, ?, ?)", works)
        self.db.executemany("INSERT INTO releases VALUES (?, ?)", releases)
        self.db.commit()

    def snapshot(self):
        return (
            self.db.execute("SELECT id, status, version FROM works ORDER BY id").fetchall(),
            self.db.execute("SELECT work_id, version FROM releases ORDER BY work_id, version").fetchall(),
        )

    def test_removed_work_with_matching_released_version_returns_exact_id(self):
        self.seed(
            [("w-1", "removed", 3), ("w-2", "removed", 2)],
            [("w-1", 2), ("w-1", 3), ("w-2", 1)],
        )
        self.assertEqual(removed_work_id(self.db, "w-1"), "w-1")
        self.assertIsNone(removed_work_id(self.db, "w-2"))

    def test_returns_none_for_other_statuses_and_missing_work(self):
        self.seed(
            [("active", "active", 1), ("draft", "draft", 1), ("archived", "archived", 2), ("none", None, 1)],
            [("active", 1), ("draft", 1), ("archived", 2), ("none", 1), ("ghost", 1)],
        )
        for work_id in ("active", "draft", "archived", "none", "ghost", "missing"):
            with self.subTest(work_id=work_id):
                self.assertIsNone(removed_work_id(self.db, work_id))

    def test_returns_none_unless_removed_version_is_positive_and_released(self):
        self.seed(
            [("zero", "removed", 0), ("negative", "removed", -2), ("unreleased", "removed", 5)],
            [("zero", 0), ("negative", -2), ("unreleased", 4)],
        )
        for work_id in ("zero", "negative", "unreleased"):
            with self.subTest(work_id=work_id):
                self.assertIsNone(removed_work_id(self.db, work_id))

    def test_returns_none_when_matching_release_version_is_not_positive(self):
        self.seed(
            [("zero-release", "removed", 1), ("negative-release", "removed", 1)],
            [("zero-release", 0), ("negative-release", -1)],
        )
        self.assertIsNone(removed_work_id(self.db, "zero-release"))
        self.assertIsNone(removed_work_id(self.db, "negative-release"))

    def test_invalid_inputs_return_none(self):
        self.seed([("w-1", "removed", 1)], [("w-1", 1)])
        invalid = [None, 1, 1.5, b"w-1", ["w-1"], {"id": "w-1"}, "", " ", "\t\n", "x" * 129]
        for value in invalid:
            with self.subTest(value=repr(value)):
                self.assertIsNone(removed_work_id(self.db, value))

    def test_max_length_boundary_and_exact_id_preserved(self):
        max_id = "空" * 128
        spaced_id = "  w spaced  "
        self.seed(
            [(max_id, "removed", 1), (spaced_id, "removed", 1), (spaced_id.strip(), "removed", 1)],
            [(max_id, 1), (spaced_id, 1), (spaced_id.strip(), 1)],
        )
        self.assertEqual(removed_work_id(self.db, max_id), max_id)
        self.assertEqual(removed_work_id(self.db, spaced_id), spaced_id)
        self.assertIsNone(removed_work_id(self.db, max_id + "x"))

    def test_parameter_binding_blocks_injection_lookup(self):
        self.seed([("w-1", "removed", 1)], [("w-1", 1)])
        for payload in ("' OR '1'='1", "w-1' --", '" OR 1=1 --'):
            with self.subTest(payload=payload):
                self.assertIsNone(removed_work_id(self.db, payload))

    def test_lookup_is_read_only_and_does_not_mutate_data(self):
        self.seed([("w-1", "removed", 1), ("w-2", "active", 1)], [("w-1", 1)])
        before = self.snapshot()
        changes_before = self.db.total_changes
        self.db.execute("PRAGMA query_only = ON")
        self.assertEqual(removed_work_id(self.db, "w-1"), "w-1")
        self.assertIsNone(removed_work_id(self.db, "w-2"))
        self.assertIsNone(removed_work_id(self.db, "missing"))
        self.assertIsNone(removed_work_id(self.db, None))
        self.db.execute("PRAGMA query_only = OFF")
        self.assertEqual(self.snapshot(), before)
        self.assertEqual(self.db.total_changes, changes_before)


if __name__ == "__main__":
    unittest.main()