"""Reject a green Gradle task that silently skipped a required test suite."""
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1] / "android"
REQUIRED = {
    "agent": {"org.kidsphone.RulesTest": 5, "org.kidsphone.ScreenTimeTest": 9, "org.kidsphone.ScheduleTest": 5,
              "org.kidsphone.SchoolTest": 3, "org.kidsphone.agent.ContactNumberTest": 2},
    "launcher": {"org.kidsphone.launcher.SmsAddressTest": 3, "org.kidsphone.launcher.SmsHistoryTest": 4, "org.kidsphone.launcher.ParentOnlyTest": 1},
}


def verify(root=ROOT):
    for module, expected in REQUIRED.items():
        folder = root / module / "build/test-results/testDebugUnitTest"
        for name, minimum in expected.items():
            report = folder / f"TEST-{name}.xml"
            if not report.is_file():
                raise SystemExit(f"Missing Android unit suite {name}")
            suite = ElementTree.parse(report).getroot()
            cases = suite.findall("testcase")
            if (suite.get("name") != name or len(cases) < minimum or
                    any(suite.findall(".//" + tag) for tag in ("failure", "error", "skipped"))):
                raise SystemExit(f"Incomplete Android unit suite {name}")
            print(f"{name} passed {len(cases)} tests")


if __name__ == "__main__":
    verify()
