#!/usr/bin/env python3
"""What fills a test server's ticks, from a Java Flight Recorder recording of one server worker.

parallel-test.ps1 -Profile records server-1 of the run (server-1/server.jfr). This reads the recording's execution samples and prints, for the server
thread: the time spent in each test class's own code (its setup, its checks and what they call), the methods that take the most time with what they call
(inclusive) and by themselves (self), and our own classes by inclusive time; and the time each thread was sampled running Java, for the rest of the JVM.

    python scripts/perf/server_profile.py --jfr build/parallel-verification/<run>/server-1/server.jfr --jfr-tool <jdk>/bin/jfr.exe [--top 40]

A sample is one thread running Java code at the recording's sampling period (10 ms under the profile settings), so samples times 10 ms is that thread's
CPU time in Java; a thread that waits (a chunk load, a lock, sleeping) is not sampled. A sample counts once for each method on its stack, so inclusive
times of methods that call each other overlap.
"""
import argparse
import collections
import re
import subprocess

THREAD = re.compile(r'sampledThread = "([^"]*)"')
FRAME = re.compile(r"^\s+(\S.*?)\s+line:\s*(-?\d+)\s*$")
OURS = "com.nullandkale.nullspace."
SERVER = "Server thread"


def method_of(frame):
    """The method of a frame, without its arguments: package.Class.method."""
    return frame.split("(")[0]


def class_of(frame):
    method = method_of(frame)
    return method.rsplit(".", 1)[0] if "." in method else method


def test_class(frame):
    """The test class a frame is in (its lambdas and nested classes included), or None: our classes whose name ends in GameTest or GameTests."""
    name = class_of(frame)
    if not name.startswith(OURS):
        return None
    outer = name.split("$")[0]
    return outer if outer.endswith("GameTest") or outer.endswith("GameTests") else None


def stacks(jfr, tool):
    """Each execution sample as (thread, frames from the leaf outward)."""
    proc = subprocess.Popen([tool, "print", "--events", "jdk.ExecutionSample", "--stack-depth", "128", jfr], stdout=subprocess.PIPE, text=True, errors="replace")
    thread = None
    frames = None
    for line in proc.stdout:
        m = THREAD.search(line)
        if m:
            thread = m.group(1)
            continue
        if "stackTrace = [" in line:
            frames = []
            continue
        if frames is not None:
            m = FRAME.match(line)
            if m:
                frames.append(m.group(1))
                continue
            if line.strip() == "...":
                continue
            if line.strip().startswith("]"):
                yield thread, frames
                frames = None
    proc.wait()


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--jfr", required=True)
    ap.add_argument("--jfr-tool", default="jfr")
    ap.add_argument("--top", type=int, default=40)
    ap.add_argument("--period-ms", type=float, default=10.0, help="the recording's sampling period for Java code")
    a = ap.parse_args()
    threads = collections.Counter()
    server = 0
    tests = collections.Counter()
    inclusive = collections.Counter()
    selfs = collections.Counter()
    ours = collections.Counter()
    for thread, frames in stacks(a.jfr, a.jfr_tool):
        # Thread pools share a name but for a number: one line for the pool.
        threads[re.sub(r"[-#]?\d+$", "", thread or "?")] += 1
        if thread != SERVER or not frames:
            continue
        server += 1
        selfs[method_of(frames[0])] += 1
        for method in {method_of(f) for f in frames}:
            inclusive[method] += 1
        for name in {class_of(f).split("$")[0] for f in frames if class_of(f).startswith(OURS)}:
            ours[name] += 1
        # The test whose code is innermost on the stack: what a test's own code (and what it calls) costs the server.
        owner = next((t for t in (test_class(f) for f in frames) if t), None)
        if owner:
            tests[owner] += 1

    def seconds(n):
        return n * a.period_ms / 1000

    def table(title, counter, total):
        print(f"\n## {title}")
        for name, n in counter.most_common(a.top):
            print(f"{seconds(n):9.1f} s {100 * n / max(total, 1):5.1f}%  {name}")

    print(f"Server thread: {seconds(server):.1f} s of Java sampled; all threads: {seconds(sum(threads.values())):.1f} s")
    in_tests = sum(tests.values())
    print(f"In test classes' own code (setup, checks and what they call): {seconds(in_tests):.1f} s, {100 * in_tests / max(server, 1):.1f}% of the server thread")
    table("Server thread by test class (inclusive)", tests, server)
    table("Server thread by method (inclusive)", inclusive, server)
    table("Server thread by method (self)", selfs, server)
    table("Server thread by our class (inclusive)", ours, server)
    table("Threads (all samples)", threads, sum(threads.values()))


if __name__ == "__main__":
    main()
