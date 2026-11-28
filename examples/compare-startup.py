#!/usr/bin/env python3
# Copyright (c) 2026 Mirko Klemm
# SPDX-License-Identifier: MIT
"""Time prebuilt Timebill applications until a real HTTP request reads the seeded graphs."""

import argparse
import json
from pathlib import Path
import socket
import statistics
import subprocess
import tempfile
import time
from urllib.error import URLError
from urllib.request import urlopen

EXAMPLES = Path(__file__).resolve().parent
APPS = ("timebill-web", "timebill-cdi", "timebill-ktor")


def measure(app, payara, java):
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        command = [java, f"-Dhardgraph.file={root / 'timebill.mv'}"]
        if app == "timebill-ktor":
            libs = EXAMPLES / app / "build/install" / app / "lib"
            command += [f"-Dhttp.port={port}", "-cp", str(libs / "*"),
                        "net.codesup.hardgraph.example.ktor.TimebillApplicationKt"]
        else:
            war = EXAMPLES / app / "build/libs" / f"{app}.war"
            command += ["-jar", payara, "--nocluster", "--rootdir", str(root / "server"),
                        "--port", str(port), "--contextroot", "/", "--deploy", str(war)]

        with (root / "server.log").open("w+") as log:
            start = time.monotonic()
            process = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT)
            try:
                while process.poll() is None and time.monotonic() - start < 90:
                    try:
                        with urlopen(f"http://127.0.0.1:{port}/api/workspaces", timeout=3) as response:
                            rows = json.load(response)
                        if len(rows) == 3 and all(row["name"] and row["tasks"] == 3 for row in rows):
                            return time.monotonic() - start
                    except (URLError, TimeoutError, ConnectionError, ValueError):
                        pass
                    time.sleep(0.05)
                log.seek(0)
                raise RuntimeError(f"{app} failed readiness:\n{log.read()[-5000:]}")
            finally:
                process.terminate()
                try:
                    process.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--payara-jar", required=True)
    parser.add_argument("--java", default="java")
    parser.add_argument("--rounds", type=int, default=6)
    args = parser.parse_args()
    if args.rounds < 1:
        parser.error("--rounds must be positive")
    results = {app: [] for app in APPS}
    for round_number in range(args.rounds):
        first = round_number % len(APPS)
        for app in APPS[first:] + APPS[:first]:
            elapsed = measure(app, args.payara_jar, args.java)
            results[app].append(elapsed)
            print(f"Round {round_number + 1}: {app} {elapsed:.3f} s", flush=True)
    for app, times in results.items():
        print(f"{app}: median {statistics.median(times):.3f} s, range {min(times):.3f}–{max(times):.3f} s")


if __name__ == "__main__":
    main()
