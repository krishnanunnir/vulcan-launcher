#!/usr/bin/env python3
"""
Repeatable user-centric performance benchmark for Vulcan Launcher.

Measures the metrics an average user feels every day across multiple rounds and
prints a structured summary + JSON report so regressions are caught before shipping.

Usage:
  ANDROID_SERIAL=<serial> tools/perf/user-metrics.py <label> [--rounds 3] [--apk path/to.apk]
  tools/perf/user-metrics.py --compare .local/perf/user-*.json

Metrics:
  - APK size (KB, if --apk given)
  - Cold start TTID (ms, median of max(3, rounds) force-stops)
  - Warm return drawer open (p50/p95/p99 ms, jank %, frames, views kept onStop)
  - Drawer scroll smoothness (p50/p95/p99 ms, jank %)
  - Search keystroke latency (p50/p95/p99 ms, jank %)
  - Background CPU while stopped (ms of CPU time over 2 s in Settings)
  - Memory ceilings (PSS MB): idle home, drawer open, background onStop, TRIM_MEMORY_BACKGROUND
"""

import argparse
import json
import os
import re
import statistics
import subprocess
import sys
import time

PKG = "dev.vulcanlauncher"


def adb(serial, *args, check=False, timeout=60):
    cmd = ["adb", "-s", serial, *args]
    res = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
    if check and res.returncode != 0:
        raise RuntimeError(f"adb failed ({' '.join(args)}): {res.stderr.strip()}")
    return res.stdout


def sh(serial, cmd, timeout=60):
    return adb(serial, "shell", cmd, timeout=timeout)


def key(serial, code, wait=0.6):
    sh(serial, f"input keyevent KEYCODE_{code}")
    time.sleep(wait)


def swipe(serial, x1, y1, x2, y2, ms=220, wait=0.8):
    sh(serial, f"input swipe {x1} {y1} {x2} {y2} {ms}")
    time.sleep(wait)


def tap(serial, x, y, wait=0.6):
    sh(serial, f"input tap {x} {y}")
    time.sleep(wait)


def dump_ui(serial):
    for _ in range(3):
        out = adb(serial, "exec-out", "uiautomator dump /dev/tty", timeout=30)
        if "<hierarchy" in out:
            return out
        time.sleep(0.5)
    return ""


def find_node(serial, text):
    xml = dump_ui(serial)
    for node in re.findall(r"<node [^>]+>", xml):
        if f'text="{text}"' in node or f'content-desc="{text}"' in node or f'hint="{text}"' in node:
            m = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
            if m:
                x1, y1, x2, y2 = map(int, m.groups())
                return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def drawer_open(serial):
    return "Search apps" in dump_ui(serial)


def dismiss_welcome(serial):
    for _ in range(4):
        xml = dump_ui(serial)
        m = re.search(
            r'text="(Get started|Start fresh|Skip|Done|Not now)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',
            xml,
        )
        if not m:
            break
        x1, y1, x2, y2 = map(int, m.groups()[1:])
        tap(serial, (x1 + x2) // 2, (y1 + y2) // 2, wait=1.2)


def meminfo(serial):
    raw = sh(serial, f"dumpsys meminfo {PKG}")
    def grab(pat):
        m = re.search(pat, raw)
        return int(m.group(1)) if m else None
    return {
        "pss_kb": grab(r"TOTAL PSS:\s+(\d+)"),
        "java_kb": grab(r"Java Heap:\s+(\d+)"),
        "native_kb": grab(r"Native Heap:\s+(\d+)"),
        "graphics_kb": grab(r"Graphics:\s+(\d+)"),
        "views": grab(r"Views:\s+(\d+)"),
    }


def gfxinfo(serial):
    raw = sh(serial, f"dumpsys gfxinfo {PKG}")
    def grab_int(pat):
        m = re.search(pat, raw)
        return int(m.group(1)) if m else None
    def grab_float(pat):
        m = re.search(pat, raw)
        return float(m.group(1)) if m else None
    return {
        "frames": grab_int(r"Total frames rendered:\s+(\d+)") or 0,
        "jank_pct": grab_float(r"Janky frames:\s+\d+\s+\(([\d.]+)%\)"),
        "legacy_jank_pct": grab_float(r"Janky frames \(legacy\):\s+\d+\s+\(([\d.]+)%\)"),
        "p50_ms": grab_int(r"\n\s*50th percentile:\s+(\d+)ms"),
        "p90_ms": grab_int(r"\n\s*90th percentile:\s+(\d+)ms"),
        "p95_ms": grab_int(r"\n\s*95th percentile:\s+(\d+)ms"),
        "p99_ms": grab_int(r"\n\s*99th percentile:\s+(\d+)ms"),
    }


def cpu_ticks(serial):
    pid = sh(serial, f"pidof {PKG}").strip().split()
    if not pid:
        return None
    stat = sh(serial, f"cat /proc/{pid[0]}/stat").strip()
    if not stat or ")" not in stat:
        return None
    fields = stat.split(")", 1)[1].strip().split()
    # fields[11]=utime, fields[12]=stime (1-based: 14 and 15 after state at index 0)
    if len(fields) < 13:
        return None
    return int(fields[11]) + int(fields[12])


def ensure_drawer_open(serial, cx, h):
    for _ in range(3):
        swipe(serial, cx, int(h * 0.68), cx, int(h * 0.22), ms=200, wait=1.0)
        if drawer_open(serial):
            return True
        key(serial, "HOME", wait=0.8)
    return False


def screen_size(serial):
    out = sh(serial, "wm size")
    m = re.search(r"(\d+)x(\d+)", out)
    return (int(m.group(1)), int(m.group(2))) if m else (1080, 2400)


def med(vals):
    clean = [v for v in vals if v is not None]
    return round(statistics.median(clean), 2) if clean else None


def measure(serial, label, rounds, apk_path):
    w, h = screen_size(serial)
    cx = w // 2

    # Device metadata
    sdk = sh(serial, "getprop ro.build.version.sdk").strip()
    mem_total_kb = None
    m = re.search(r"MemTotal:\s+(\d+)", sh(serial, "cat /proc/meminfo"))
    if m:
        mem_total_kb = int(m.group(1))
    pkg_info = sh(serial, f"dumpsys package {PKG}")
    ver_name = (re.search(r"versionName=(\S+)", pkg_info) or [None, "?"])[1]
    ver_code = (re.search(r"versionCode=(\d+)", pkg_info) or [None, "?"])[1]
    apk_bytes = os.path.getsize(apk_path) if apk_path and os.path.exists(apk_path) else None

    # Ensure unlocked, home active, welcome dismissed, disk cache warm
    sh(serial, "input keyevent KEYCODE_WAKEUP")
    sh(serial, "wm dismiss-keyguard")
    key(serial, "HOME", wait=1.2)
    dismiss_welcome(serial)
    if ensure_drawer_open(serial, cx, h):
        swipe(serial, cx, int(h * 0.72), cx, int(h * 0.30), ms=280, wait=0.8)
        key(serial, "HOME", wait=1.0)

    # 1. Cold start (max(3, rounds) runs)
    cold_runs = max(3, rounds)
    cold_ms = []
    for _ in range(cold_runs):
        sh(serial, "logcat -c")
        sh(serial, f"am force-stop {PKG}")
        time.sleep(1.0)
        key(serial, "HOME", wait=2.5)
        logs = sh(serial, "logcat -d")
        hits = re.findall(rf"Displayed {re.escape(PKG)}/\.MainActivity[^+]*\+(\d+)ms", logs)
        if hits:
            cold_ms.append(int(hits[-1]))

    # 2. Idle home PSS
    key(serial, "HOME", wait=4.0)
    idle_mem = meminfo(serial)

    # 3. Cold drawer open
    sh(serial, f"dumpsys gfxinfo {PKG} reset")
    ensure_drawer_open(serial, cx, h)
    cold_drawer_gfx = gfxinfo(serial)
    drawer_mem = meminfo(serial)

    # 4. Multi-round interactive measurements
    scroll_samples = []
    search_samples = []
    warm_return_samples = []
    bg_stop_pss = []
    bg_stop_views = []
    bg_cpu_ms = []

    for r in range(rounds):
        # 4a. Drawer scroll (2 up/down pairs)
        if not drawer_open(serial):
            ensure_drawer_open(serial, cx, h)
        sh(serial, f"dumpsys gfxinfo {PKG} reset")
        for _ in range(2):
            swipe(serial, cx, int(h * 0.75), cx, int(h * 0.30), ms=280, wait=0.5)
            swipe(serial, cx, int(h * 0.38), cx, int(h * 0.72), ms=280, wait=0.5)
        scroll_samples.append(gfxinfo(serial))

        # 4b. Search keystroke latency
        pos = find_node(serial, "Search apps")
        if pos:
            tap(serial, pos[0], pos[1], wait=0.6)
            sh(serial, f"dumpsys gfxinfo {PKG} reset")
            sh(serial, "input text cam")
            time.sleep(0.5)
            for _ in range(3):
                sh(serial, "input keyevent KEYCODE_DEL")
                time.sleep(0.15)
            sh(serial, "input text set")
            time.sleep(0.5)
            search_samples.append(gfxinfo(serial))
            key(serial, "BACK", wait=0.4)
            key(serial, "BACK", wait=0.4)

        # 4c. Leave to Settings (onStop) -> sample bg PSS + Views + CPU ticks -> return -> warm drawer open
        key(serial, "HOME", wait=0.5)
        sh(serial, "am start -n com.android.settings/.Settings >/dev/null 2>&1")
        time.sleep(2.5)
        t0 = cpu_ticks(serial)
        time.sleep(2.0)
        t1 = cpu_ticks(serial)
        if t0 is not None and t1 is not None:
            # Linux USER_HZ is 100 -> 1 tick = 10 ms
            bg_cpu_ms.append((t1 - t0) * 10)
        bg_m = meminfo(serial)
        bg_stop_pss.append(bg_m["pss_kb"])
        bg_stop_views.append(bg_m["views"])

        key(serial, "HOME", wait=0.8)
        sh(serial, f"dumpsys gfxinfo {PKG} reset")
        swipe(serial, cx, int(h * 0.68), cx, int(h * 0.22), ms=200, wait=1.0)
        warm_return_samples.append(gfxinfo(serial))

    # 5. Real memory pressure: TRIM_MEMORY_BACKGROUND
    key(serial, "HOME", wait=0.4)
    sh(serial, "am start -n com.android.settings/.Settings >/dev/null 2>&1")
    time.sleep(1.5)
    sh(serial, f"am send-trim-memory {PKG} BACKGROUND")
    time.sleep(2.0)
    trim_bg_mem = meminfo(serial)
    key(serial, "HOME", wait=0.5)

    def kb_to_mb(v):
        return round(v / 1024.0, 1) if v is not None else None

    result = {
        "label": label,
        "version": ver_name,
        "version_code": ver_code,
        "sdk": sdk,
        "device_ram_mb": round(mem_total_kb / 1024.0) if mem_total_kb else None,
        "rounds": rounds,
        "apk_kb": round(apk_bytes / 1024.0, 1) if apk_bytes else None,
        "cold_start_ms_runs": cold_ms,
        "cold_start_ms_median": med(cold_ms),
        "idle_home_pss_mb": kb_to_mb(idle_mem["pss_kb"]),
        "drawer_open_pss_mb": kb_to_mb(drawer_mem["pss_kb"]),
        "bg_onstop_pss_mb": kb_to_mb(med(bg_stop_pss)),
        "bg_onstop_views": med(bg_stop_views),
        "bg_cpu_ms_2s": med(bg_cpu_ms),
        "trim_bg_pss_mb": kb_to_mb(trim_bg_mem["pss_kb"]),
        "trim_bg_views": trim_bg_mem["views"],
        "cold_drawer_p50_ms": cold_drawer_gfx["p50_ms"],
        "cold_drawer_p95_ms": cold_drawer_gfx["p95_ms"],
        "warm_return_p50_ms": med([s["p50_ms"] for s in warm_return_samples]),
        "warm_return_p95_ms": med([s["p95_ms"] for s in warm_return_samples]),
        "warm_return_p99_ms": med([s["p99_ms"] for s in warm_return_samples]),
        "warm_return_frames": med([s["frames"] for s in warm_return_samples]),
        "scroll_p50_ms": med([s["p50_ms"] for s in scroll_samples]),
        "scroll_p95_ms": med([s["p95_ms"] for s in scroll_samples]),
        "scroll_jank_pct": med([s["jank_pct"] for s in scroll_samples]),
        "scroll_legacy_jank_pct": med([s["legacy_jank_pct"] for s in scroll_samples]),
        "search_p50_ms": med([s["p50_ms"] for s in search_samples]),
        "search_p95_ms": med([s["p95_ms"] for s in search_samples]),
        "search_jank_pct": med([s["jank_pct"] for s in search_samples]),
        "raw": {
            "warm_return": warm_return_samples,
            "scroll": scroll_samples,
            "search": search_samples,
            "bg_stop_pss_kb": bg_stop_pss,
            "bg_stop_views": bg_stop_views,
            "bg_cpu_ms": bg_cpu_ms,
        },
    }
    return result


def print_table(items):
    hdr = (
        "| Label | Ver | APK KB | Cold ms | Warm p50/p95 ms (frames) | Scroll p50/p95 (leg.jank) | "
        "Search p50/p95 | Idle MB | Drawer MB | Bg onStop MB (views, cpu) | TRIM_BG MB (views) |"
    )
    sep = "|---|---|---:|---:|---|---|---|---:|---:|---|---|"
    print(hdr)
    print(sep)
    for d in items:
        print(
            f"| {d['label']} | {d['version']} | {d.get('apk_kb') or '-'} | {d['cold_start_ms_median']} | "
            f"{d['warm_return_p50_ms']}/{d['warm_return_p95_ms']} ({d['warm_return_frames']}) | "
            f"{d['scroll_p50_ms']}/{d['scroll_p95_ms']} ({d['scroll_legacy_jank_pct']}%) | "
            f"{d['search_p50_ms']}/{d['search_p95_ms']} | "
            f"{d['idle_home_pss_mb']} | {d['drawer_open_pss_mb']} | "
            f"{d['bg_onstop_pss_mb']} ({d['bg_onstop_views']}, {d['bg_cpu_ms_2s']}ms) | "
            f"{d['trim_bg_pss_mb']} ({d['trim_bg_views']}) |"
        )


def main():
    p = argparse.ArgumentParser()
    p.add_argument("label", nargs="?")
    p.add_argument("--rounds", type=int, default=3)
    p.add_argument("--apk", default=None)
    p.add_argument("--out", default=None)
    p.add_argument("--compare", nargs="+", default=None)
    args = p.parse_args()

    if args.compare:
        items = [json.load(open(f)) for f in args.compare]
        print_table(items)
        return

    if not args.label:
        sys.exit("usage: ANDROID_SERIAL=<serial> user-metrics.py <label> [--rounds 3] [--apk path]")
    serial = os.environ.get("ANDROID_SERIAL")
    if not serial:
        sys.exit("set ANDROID_SERIAL (adb devices -l)")

    res = measure(serial, args.label, args.rounds, args.apk)
    out_dir = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".local", "perf")
    os.makedirs(out_dir, exist_ok=True)
    out_path = args.out or os.path.join(out_dir, f"user-{args.label}.json")
    with open(out_path, "w") as f:
        json.dump(res, f, indent=2)
    print_table([res])
    print(f"Saved: {out_path}", file=sys.stderr)


if __name__ == "__main__":
    main()
