#!/usr/bin/env python3
"""Writes settings.json, the UI sweep's table, from the app's real LOOKS list.

The table is made by SettingsTableTest (a JVM unit test) from LOOKS and strings.xml, so it can't drift from the
source the way the old Kotlin parser here did. Needs JDK 21 (JAVA_HOME) like any Gradle run.
"""
import json
import os
import subprocess
import sys

ROOT = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(ROOT))


def main():
    env = dict(os.environ, VULCAN_WRITE_SETTINGS="1")
    r = subprocess.run(["./gradlew", "-q", "testDebugUnitTest", "--rerun", "--tests", "*SettingsTableTest*"],
                       cwd=REPO, env=env)
    if r.returncode:
        sys.exit(r.returncode)
    entries = json.load(open(os.path.join(ROOT, "settings.json")))
    print(f"settings: {len(entries)}  total values: {sum(len(e['values']) for e in entries)}")


if __name__ == "__main__":
    main()
