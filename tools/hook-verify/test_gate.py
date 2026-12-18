"""python -m unittest discover tools/hook-verify"""
import contextlib
import hashlib
import io
import json
import os
import shutil
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gate

COMMIT = "abc1234"


class TestGate(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.d, True)
        self.base = os.path.join(self.d, "baseline")
        self.apk = self.build(COMMIT)
        self.run_gate("accept", self.result(451, Seen="HOOKED", Typing="HOOKED", Icons="BROKEN"), self.result(459, Seen="HOOKED"))

    def build(self, commit):
        p = os.path.join(self.d, commit + ".apk")
        with zipfile.ZipFile(p, "w") as z:
            z.writestr("classes2.dex", gate.CONFIG + b"\0" + bytes([len(commit)]) + commit.encode() + b"\0")
        return p

    def result(self, code, commit=COMMIT, **features):
        p = os.path.join(self.d, f"{code}-{len(os.listdir(self.d))}.json")
        with open(p, "w") as f:
            json.dump({"version": f"{code}.0", "versionCode": code, "moduleCommit": commit, "features": features}, f)
        return p

    def run_gate(self, *a):
        with contextlib.redirect_stdout(io.StringIO()) as out:
            rc = gate.main(["--baseline", self.base, *a])
        return rc, out.getvalue()

    def check(self, *results, apk=None):
        out = os.path.join(self.d, "compat.out")
        rc, text = self.run_gate("check", "--apk", apk or self.apk, "--out", out, *results)
        with open(out) as f:
            data = json.load(f)
        self.assertEqual(data["passed"], rc == 0)
        return rc, text, data

    def test_same_or_more_passes(self):
        rc, _, data = self.check(self.result(451, Seen="HOOKED", Typing="HOOKED", Icons="HOOKED", New="BROKEN"),
                                 self.result(459, Seen="HOOKED"), self.result(460, Seen="BROKEN"))
        self.assertEqual(rc, 0)
        with open(self.apk, "rb") as f:
            self.assertEqual(data["apk"], hashlib.sha256(f.read()).hexdigest())
        self.assertEqual(data["versions"][0]["hooked"], ["Icons", "Seen", "Typing"])

    def test_a_lost_feature_fails(self):
        for state in ({"Typing": "BROKEN"}, {"Typing": "SILENT"}, {}):
            rc, text, _ = self.check(self.result(451, Seen="HOOKED", **state), self.result(459, Seen="HOOKED"))
            self.assertEqual(rc, 1)
            self.assertIn("Instagram 451.0: lost Typing", text)

    def test_an_unchecked_version_fails(self):
        self.assertIn("451.0: not checked", self.check(self.result(459, Seen="HOOKED"))[1])

    def test_the_apk_must_come_from_the_checked_commit(self):
        ok = [self.result(451, Seen="HOOKED", Typing="HOOKED"), self.result(459, Seen="HOOKED")]
        self.assertIn("not built from", self.check(*ok, apk=self.build("fff0000"))[1])
        self.assertIn("not built from", self.check(*ok, apk=self.build(COMMIT + "-edited"))[1])
        edited = [self.result(451, COMMIT + "-edited", Seen="HOOKED", Typing="HOOKED"), self.result(459, Seen="HOOKED")]
        self.assertIn("not a clean commit", self.check(*edited, apk=self.build(COMMIT + "-edited"))[1])

    def test_accept_never_removes(self):
        self.run_gate("accept", self.result(451, Seen="HOOKED", Extra="HOOKED"))
        with open(os.path.join(self.base, "451.0.json")) as f:
            self.assertEqual(json.load(f)["hooked"], ["Extra", "Seen", "Typing"])

    def test_no_baselines_is_not_a_pass(self):
        shutil.rmtree(self.base)
        self.assertEqual(self.check(self.result(459, Seen="HOOKED"))[0], 1)


if __name__ == "__main__":
    unittest.main()
