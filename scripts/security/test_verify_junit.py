import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from xml.etree import ElementTree

from verify_junit import BASELINE, verify


class JunitEvidenceTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name)
        self.marker = self.directory / ".started"
        self.marker.touch()
        # Use a fixed start time before the synthetic test timestamps.
        os.utime(self.marker, (1767225600, 1767225600))

    def report(self, suite, count, *, status=None, reported=True, timestamp="2026-01-01T00:00:02Z"):
        attributes = {"name": suite, "tests": str(count), "timestamp": timestamp}
        for field, tag in (("failures", "failure"), ("errors", "error"), ("skipped", "skipped")):
            attributes[field] = str(int(reported and status == tag))
        root = ElementTree.Element("testsuite", attributes)
        for index in range(count):
            case = ElementTree.SubElement(root, "testcase", name=f"case{index}")
            if index == 0 and status:
                ElementTree.SubElement(case, status)
        path = self.directory / f"TEST-{suite}.xml"
        ElementTree.ElementTree(root).write(path, encoding="utf-8")
        return path

    def test_every_module_accepts_a_complete_passing_inventory(self):
        for module, suites in BASELINE.items():
            with self.subTest(module=module):
                paths = [self.report(suite, count) for suite, count in suites.items()]
                self.assertEqual(verify(module, self.directory, self.marker), sum(suites.values()))
                for path in paths:
                    path.unlink()

    def test_cli_blocks_missing_empty_and_partial_evidence(self):
        suite, minimum = next(iter(BASELINE["projects"].items()))
        verifier = Path(__file__).with_name("verify_junit.py")
        for count in (None, 0, minimum):
            with self.subTest(count=count):
                if count is not None:
                    self.report(suite, count)
                result = subprocess.run(
                    [sys.executable, "-B", str(verifier), "projects", str(self.directory), str(self.marker)],
                    capture_output=True, text=True, check=False,
                )
                self.assertEqual(result.returncode, 1, result.stdout)

    def test_reduced_test_count_cannot_pass_with_the_right_suite_name(self):
        suite, minimum = next(iter(BASELINE["tasks"].items()))
        self.report(suite, minimum - 1)
        with self.assertRaises(ValueError):
            verify("tasks", self.directory, self.marker)

    def test_failure_error_and_skip_are_rejected_even_with_forged_totals(self):
        suite, minimum = next(iter(BASELINE["tasks"].items()))
        for status in ("failure", "error", "skipped"):
            for reported in (True, False):
                with self.subTest(status=status, reported=reported):
                    self.report(suite, minimum, status=status, reported=reported)
                    with self.assertRaises(ValueError):
                        verify("tasks", self.directory, self.marker)

    def test_stale_and_invalid_xml_cannot_pass(self):
        suite, minimum = next(iter(BASELINE["tasks"].items()))
        path = self.report(suite, minimum, timestamp="2025-12-31T23:59:59Z")
        with self.assertRaises(ValueError):
            verify("tasks", self.directory, self.marker)
        self.report(suite, minimum)
        os.utime(path, (1767225599, 1767225599))
        with self.assertRaises(ValueError):
            verify("tasks", self.directory, self.marker)
        path.write_text("<testsuite", encoding="utf-8")
        with self.assertRaises(ElementTree.ParseError):
            verify("tasks", self.directory, self.marker)


if __name__ == "__main__":
    unittest.main()
