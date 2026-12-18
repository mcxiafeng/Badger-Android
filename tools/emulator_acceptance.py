"""Run the Den settings navigation check on an already running Android emulator."""

import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
from datetime import datetime
from uuid import uuid4


ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "top.mcxiafeng.badger.den"
COMMAND_TIMEOUT = 45
EMULATOR_SERIAL = re.compile(r"emulator-\d+")
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"


class Blocked(Exception):
    """The test environment cannot run the scenario."""


class Mismatch(Exception):
    """An observed screen did not match the expected user path."""


def run_command(*args):
    try:
        return subprocess.run(args, cwd=ROOT, capture_output=True, timeout=COMMAND_TIMEOUT)
    except (OSError, subprocess.TimeoutExpired) as error:
        raise Blocked(f"{Path(args[0]).name} 未能执行（{type(error).__name__}）。") from error


def sdk_adb():
    sdk_locations = [os.getenv("ANDROID_HOME"), os.getenv("ANDROID_SDK_ROOT")]
    local_properties = ROOT / "local.properties"
    if local_properties.is_file():
        match = re.search(r"^\s*sdk\.dir\s*=\s*(.+)$", local_properties.read_text(encoding="utf-8"), re.M)
        if match:
            sdk_locations.append(match[1].strip().replace(r"\:", ":").replace("\\\\", "/"))
    executable = "adb.exe" if os.name == "nt" else "adb"
    for location in filter(None, sdk_locations):
        candidate = Path(location) / "platform-tools" / executable
        if candidate.is_file():
            return str(candidate.resolve())
    raise Blocked("请先通过项目的 sdk.dir 或 ANDROID_HOME 配置 Android SDK platform-tools。")


def select_emulator(adb, requested):
    result = run_command(adb, "devices")
    if result.returncode != 0:
        raise Blocked("无法从 SDK adb 获取已连接的设备。")
    ready = re.findall(r"^(emulator-\d+)[ \t]+device[ \t]*\r?$", result.stdout.decode("utf-8", "replace"), re.M)
    if requested and requested not in ready:
        raise Blocked(f"指定模拟器 {requested} 未在线。")
    if not requested and len(ready) != 1:
        raise Blocked("需要一台已启动的 Android 模拟器；有多台时用 --serial 指定。")
    serial = requested or ready[0]
    if adb_text(adb, serial, "shell", "getprop", "sys.boot_completed") != "1":
        raise Blocked(f"{serial} 尚未完成启动。")
    avd_name = adb_text(adb, serial, "emu", "avd", "name").splitlines()
    if not avd_name or avd_name[0].startswith(("KO", "error")):
        raise Blocked(f"无法确认 {serial} 的 AVD 身份。")
    return serial, avd_name[0]


def adb_text(adb, serial, *args):
    result = run_command(adb, "-s", serial, *args)
    if result.returncode != 0:
        raise Blocked(f"模拟器 {serial} 的 adb {args[0]} 命令失败，退出码 {result.returncode}。")
    return result.stdout.decode("utf-8", "replace").strip()


def describe_device(adb, serial, avd):
    if not adb_text(adb, serial, "shell", "pm", "path", PACKAGE).startswith("package:"):
        raise Blocked("模拟器未安装 Badger Den。请先构建并安装匹配 ABI 的 Den APK。")
    package_info = adb_text(adb, serial, "shell", "dumpsys", "package", PACKAGE)
    version = re.search(r"^\s*versionName=(\S+)", package_info, re.M)
    return {
        "serial": serial,
        "avd": avd,
        "api": adb_text(adb, serial, "shell", "getprop", "ro.build.version.sdk"),
        "version": version[1] if version else "未取得版本号",
    }


class DeviceSession:
    def __init__(self, serial, output):
        self.cli = shutil.which("agent-device")
        if not self.cli:
            raise Blocked("PATH 中没有 agent-device。")
        if os.getenv("AGENT_DEVICE_DAEMON_BASE_URL"):
            raise Blocked("模拟器验收需要本机 agent-device 会话。")
        self.serial = serial
        self.session = f"badger-acceptance-{uuid4().hex}"
        self.state = output / "device-state"

    def call(self, *args):
        result = run_command(self.cli, *args, "--session", self.session, "--state-dir", str(self.state), "--json")
        try:
            payload = json.loads(result.stdout)
        except ValueError as error:
            raise Blocked(f"agent-device {args[0]} 未返回有效 JSON（退出码 {result.returncode}）。") from error
        if result.returncode != 0 or not payload.get("success"):
            code = (payload.get("error") or {}).get("code", f"退出码 {result.returncode}")
            raise Blocked(f"agent-device {args[0]} 失败（{code}）。")
        return payload.get("data", {})

    def snapshot(self):
        data = self.call("snapshot", "--force-full")
        if data.get("appBundleId") != PACKAGE or not data.get("nodes"):
            raise Blocked("未取得 Den 前台页面的语义树。")
        return data["nodes"]

    def press(self, nodes, label):
        matches = [node for node in nodes if has_label(node, label)]
        if len(matches) != 1 or not matches[0].get("ref"):
            raise Blocked(f"无法唯一定位「{label}」入口，匹配到 {len(matches)} 个节点。")
        self.call("press", "@" + matches[0]["ref"], "--settle")

    def screenshot(self, file):
        self.call("screenshot", str(file))
        if not file.is_file() or file.read_bytes()[:len(PNG_SIGNATURE)] != PNG_SIGNATURE:
            raise Blocked(f"未取得 {file.name} 的实际 PNG 截图。")


def has_label(node, label):
    return node.get("visibleToUser", True) and label in (node.get("label"), node.get("text"))


def observe(session, steps, name, present, absent=()):
    nodes = session.snapshot()
    counts = {label: sum(has_label(node, label) for node in nodes) for label in (*present, *absent)}
    passed = all(counts[label] > 0 for label in present) and all(counts[label] == 0 for label in absent)
    steps.append({"name": name, "expected": {"present": present, "absent": absent}, "observed": counts, "passed": passed})
    if not passed:
        raise Mismatch(f"{name}的元素与预期不符。")
    return nodes


def settings_round_trip(session, steps, output):
    initial = session.call("open", PACKAGE, "--platform", "android", "--serial", session.serial,
                           "--android-device-allowlist", session.serial, "--relaunch", "--no-test-ime", "--no-record")
    if initial.get("serial") != session.serial or initial.get("appBundleId") != PACKAGE:
        raise Blocked("打开应用后，目标序列号或应用包与预检不一致。")
    session.press(session.snapshot(), "我的")
    mine = observe(session, steps, "进入我的", ("我的", "设置"), ("UI 设置",))
    session.press(mine, "设置")
    settings = observe(session, steps, "打开设置", ("设置", "返回", "UI 设置"))
    session.screenshot(output / "settings.png")
    session.press(settings, "UI 设置")
    observe(session, steps, "打开 UI 设置", ("UI 设置", "返回"), ("设置",))
    session.screenshot(output / "ui-settings.png")
    session.call("back", "--system", "--settle")
    observe(session, steps, "系统返回设置", ("设置", "UI 设置", "返回"))
    session.call("back", "--system", "--settle")
    observe(session, steps, "系统返回我的", ("我的", "设置"), ("UI 设置",))


def write_evidence(output, device, steps, status, detail):
    screenshots = [name for name in ("settings.png", "ui-settings.png") if (output / name).is_file()]
    directory = output.relative_to(ROOT) if output.is_relative_to(ROOT) else output
    result = {"status": status, "detail": detail, "device": device, "steps": steps,
              "screenshots": screenshots, "output": directory.as_posix()}
    (output / "observations.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    lines = ["# Badger 模拟器验收", "", f"**{status}** {detail}", ""]
    if device:
        lines += [f"{device['avd']} · {device['serial']} · Android API {device['api']} · Den {device['version']}", ""]
    lines += [f"- {'通过' if step['passed'] else '失败'} · {step['name']}" for step in steps]
    lines += ["", "截图记录实际渲染，布局和观感供目视复核。行为判定来自实际操作和语义断言。", ""]
    lines += [f"- [{name}]({name})" for name in screenshots]
    lines += ["- [操作与语义证据](observations.json)", ""]
    (output / "report.md").write_text("\n".join(lines), encoding="utf-8")
    print(json.dumps(result))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", help="ADB emulator serial, such as emulator-5554")
    parser.add_argument("--output", type=Path, help="new directory for the report and screenshots")
    args = parser.parse_args()
    if args.serial and not EMULATOR_SERIAL.fullmatch(args.serial):
        parser.error("--serial must identify an Android emulator (emulator-<port>)")
    output = (args.output or ROOT / ".zcode" / "emulator-acceptance" / datetime.now().strftime("%Y%m%d-%H%M%S-%f")).resolve()
    output.mkdir(parents=True)
    device, steps = {}, []
    status, detail, code = "通过", "设置和 UI 设置均可打开，两次系统返回到达预期页面。", 0
    session = None
    try:
        adb = sdk_adb()
        serial, avd = select_emulator(adb, args.serial)
        device = describe_device(adb, serial, avd)
        session = DeviceSession(serial, output)
        settings_round_trip(session, steps, output)
    except Blocked as error:
        status, detail, code = "受阻", str(error), 2
    except Mismatch as error:
        status, detail, code = "失败", str(error), 1
    finally:
        if session:
            try:
                session.call("close")
            except Blocked as error:
                detail = f"{detail} 会话清理受阻：{error}"
                if code == 0:
                    status, code = "受阻", 2
        write_evidence(output, device, steps, status, detail)
    return code


if __name__ == "__main__":
    sys.exit(main())
