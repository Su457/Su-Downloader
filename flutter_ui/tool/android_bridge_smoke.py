"""Exercise real Flutter channels against the native Android engine in an emulator.

Requires a DEBUG APK and a local HTTP server serving a short sample.mp4.
The extension is registered behind the compile-time kDebugMode constant and absent from release builds.
This script refuses physical-device serials.
"""
import argparse
import json
from pathlib import Path
import re
import shlex
import subprocess
import sys
import time
import urllib.parse
import urllib.request

parser = argparse.ArgumentParser()
parser.add_argument("--serial", default="emulator-5554")
parser.add_argument("--adb", default=str(Path(__file__).resolve().parents[2] /
    "android/tools/android-sdk/platform-tools/adb.exe"))
parser.add_argument("--activity", default="com.su.downloader.debug/com.su.downloader.MainActivity")
parser.add_argument("--url", default="http://127.0.0.1:8765/sample.mp4")
args = parser.parse_args()
package = args.activity.split("/", 1)[0]
assert args.serial.startswith("emulator-"), "Use an isolated emulator only"
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

def adb(*command):
    return subprocess.check_output([args.adb, "-s", args.serial, *command]).decode("utf-8", "replace").strip()

def connect():
    global service, isolate
    pid = adb("shell", "pidof", package)
    log = adb("logcat", "-d", "--pid", pid, "-s", "flutter:I")
    port, token = re.findall(r"VM service is listening on http://127.0.0.1:(\d+)/([^/]+)/", log)[-1]
    local = adb("forward", "tcp:0", "tcp:" + port)
    service = "http://127.0.0.1:" + local + "/" + token + "/"
    vm = json.load(opener.open(service + "getVM", timeout=5))
    isolate = next(i["id"] for i in vm["result"]["isolates"] if i["name"] == "main")

def call(command, **values):
    url = service + "ext.su.bridge?" + urllib.parse.urlencode({
        "isolateId": isolate, "command": command, "args": json.dumps(values)})
    packet = json.load(opener.open(url, timeout=60))
    if "error" in packet:
        raise RuntimeError(packet["error"])
    return packet["result"]["result"]

def wait_for(check, seconds=65):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        result = check()
        if result:
            return result
        time.sleep(.3)
    raise TimeoutError("Android bridge check timed out")

def reconnect():
    def attempt():
        try:
            connect()
            return call("snapshot")
        except (IndexError, OSError, RuntimeError, subprocess.CalledProcessError):
            return None
    return wait_for(attempt, 20)

adb("shell", "am", "start", "--activity-single-top", "-n", args.activity)
initial = reconnect()
changes = {"autoUpdateYtdlp": False, "proxyEnabled": False, "usePublicStorage": False,
    "defaultDirectory": "Download/Flutter smoke", "autoClassify": False,
    "defaultContentType": "VIDEO", "defaultFormat": "mp4", "defaultQuality": "best"}
original = {key: initial["settings"][key] for key in changes}
try:
    for key, value in changes.items():
        call("updateSettings", key=key, value=value)
    # Apply startup-update choice to this isolated test process.
    adb("shell", "am", "force-stop", package)
    adb("shell", "am", "start", "-n", args.activity)
    reconnect()
    print("PASS: reconnect returns complete native snapshot", flush=True)

    def download():
        call("parse", url=args.url, autoDownload=False)
        def parsed():
            state = call("snapshot")["parse"]
            if state.get("error"):
                raise AssertionError(state["error"])
            return state if state.get("parsed") and not state["parsing"] else None
        state = wait_for(parsed)
        task_id = call("enqueue", generation=state["generation"], options={})
        def finished():
            tasks = call("snapshot")["tasks"]
            task = next(t for t in tasks if t["taskId"] == task_id)
            if task["status"] == "failed":
                raise AssertionError(task["error"])
            return task if task["status"] == "completed" else None
        task = wait_for(finished)
        history = call("history", query="sample")
        record = next(r for r in history if r["taskId"] == task_id)
        assert record["fileExists"]
        return task_id, record

    first_id, record = download()
    print("PASS: parse -> enqueue -> native engine -> history/search", flush=True)
    path = record["savePath"]
    call("historyAction", id=record["id"], action="delete", withFiles=False)
    assert not any(r["id"] == record["id"] for r in call("history", query="sample"))
    # adb shell can inspect emulator external storage; run-as is denied by FUSE.
    adb("shell", "test -f " + shlex.quote(path))
    print("PASS: deleting record preserves the downloaded file", flush=True)
    second_id, record = download()
    second_path = record["savePath"]
    call("historyAction", id=record["id"], action="delete", withFiles=True)
    assert not any(r["id"] == record["id"] for r in call("history", query="sample"))
    adb("shell", "test -d " + shlex.quote(str(Path(second_path).parent).replace("\\", "/")))
    probe = subprocess.run([args.adb, "-s", args.serial, "shell",
        "test -e " + shlex.quote(second_path)], capture_output=True)
    assert probe.returncode == 1 and not probe.stderr
    for task_id in (first_id, second_id):
        call("taskAction", taskId=task_id, action="remove")
    print("PASS: deleting record and file removes both; queue removal accepted", flush=True)
finally:
    failed = sys.exc_info()[0] is not None
    for key, value in original.items():
        try:
            call("updateSettings", key=key, value=value)
        except OSError as error:
            if not failed:
                raise
            print(f"Cleanup unavailable after emulator disconnect: {error}", flush=True)
            break
