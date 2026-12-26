"""Exercise app UI + the emulator's DNS tunnel, independent of upstream Internet access."""
import base64
import re
import subprocess
import time
import xml.etree.ElementTree as ET

def shell(cmd):
    return subprocess.check_output(["adb", "shell", cmd], timeout=15)

def tap(xml, text, attr="text"):
    item = next(node for node in ET.parse(xml).iter("node") if node.get(attr) == text)
    x, y, x2, y2 = map(int, re.findall(r"\d+", item.get("bounds")))
    shell(f"input tap {(x+x2)//2} {(y+y2)//2}")

tap("diagnostics/start.xml", "开启防护")
time.sleep(2)
shell("uiautomator dump /sdcard/running.xml")
xml = shell("cat /sdcard/running.xml").decode()
assert "停止防护" in xml, xml[:500]
for qtype in [1, 28]:
    query = bytes.fromhex("123401000001000000000000") + b"\x04test\x07dnsleaf\x07invalid\x00" + bytes([0,qtype,0,1])
    payload = base64.b64encode(query).decode()
    packet = base64.b64decode(shell(f"(echo {payload} | base64 -d; sleep 1) | timeout 3 nc -u 10.215.173.2 53 | base64"))
    assert packet[:2] == query[:2] and packet[3] & 15 == 3 and packet[12:] == query[12:], packet
time.sleep(1)
shell("uiautomator dump /sdcard/log.xml")
xml = shell("cat /sdcard/log.xml").decode()
assert "已拦截" in xml and "test.dnsleaf.invalid" in xml
print("DNS tunnel blocked both A and AAAA queries")

# Recreating the activity for a new palette must not interrupt the VPN.
def dump(name):
    shell("uiautomator dump /sdcard/gui.xml")
    xml = shell("cat /sdcard/gui.xml")
    filename = "diagnostics/" + name + ".xml"
    with open(filename, "wb") as f:
        f.write(xml)
    return filename

def theme(name, title):
    tap(dump(name + "-home"), "设置")
    settings = dump(name + "-settings")
    assert "检查更新" in open(settings, encoding="utf8").read()
    tap(settings, "配色")
    choices = dump(name + "-picker")
    tap(choices, title, "content-desc")
    time.sleep(1)
    page = dump(name)
    assert any(node.get("text") == "停止防护" for node in ET.parse(page).iter("node"))
    with open("diagnostics/" + name + ".png", "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, check=True)

theme("night", "深海冰蓝")
theme("ocean", "鲸蓝")

def has_text(xml, label):
    return any(label in node.get("text", "") for node in ET.parse(xml).iter("node"))

# Add a query outside the blocked rule. Upstream reachability is not required.
normal = bytes.fromhex("432101000001000000000000") + b"\x05other\x07dnsleaf\x07invalid\x00\x00\x01\x00\x01"
payload = base64.b64encode(normal).decode()
shell(f"(echo {payload} | base64 -d; sleep 1) | timeout 6 nc -u 10.215.173.2 53 | base64")
time.sleep(1)
tap("diagnostics/ocean.xml", "查询日志")
tap(dump("queries"), "分析日志")
page = dump("analysis")
assert has_text(page, "开始分析日志") and has_text(page, "个域名")
assert not has_text(page, "从日志选取域名")
with open("diagnostics/analysis.png", "wb") as f:
    subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, check=True)
tap(page, "查看摘要")
preview = dump("preview")
assert has_text(preview, "other.dnsleaf.invalid")
assert not has_text(preview, "test.dnsleaf.invalid") and not has_text(preview, "本地拦截")
tap(preview, "关闭")
tap(dump("after-preview"), "规则")
rules = dump("rules")
assert not has_text(rules, "小米安装器")
tap(rules, "概览")
active = dump("returned")
assert has_text(active, "停止防护")
with open("diagnostics/active.png", "wb") as f:
    subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, check=True)
# A separate test APK owns this VPN. Wait long enough to catch any competing retry.
def addresses():
    return shell("ip -4 addr show").decode()

def wait_for_tunnel(address):
    for _ in range(30):
        if address in addresses():
            return
        time.sleep(.5)
    raise AssertionError((address, addresses()))

def probe():
    packet = base64.b64decode(shell("sh /data/local/tmp/baleen-probe.sh | base64"))
    assert len(packet) >= 12 and packet[3] & 15 == 3, packet

tap(active, "设置")
tap(dump("open-settings"), "后台运行")
tap(dump("background"), "隐藏最近任务卡片")
hidden = dump("hidden")
assert any(n.get("text") == "隐藏最近任务卡片" and n.get("checked") == "true"
           for n in ET.parse(hidden).iter("node"))
with open("diagnostics/hidden.png", "wb") as f:
    subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, check=True)
tap(hidden, "关闭")
shell("input keyevent KEYCODE_HOME")
probe()
print("DNS still blocked queries while the recent task was hidden")

shell("appops set app.dnsleaf.test ACTIVATE_VPN allow")
shell("am start -W -n app.dnsleaf.test/.SwitchActivity")
wait_for_tunnel("10.233.16.1")
time.sleep(5)
assert "10.233.16.1" in addresses() and "10.215.173.1" not in addresses()
shell("am force-stop app.dnsleaf.test")
wait_for_tunnel("10.215.173.1")
probe()
print("Baleen yielded to a second VPN and restored DNS when it left")

# An update starts the application through its manifest receiver, with no UI.
shell("input keyevent KEYCODE_HOME")
subprocess.run(["adb", "install", "-r", "-t", "Baleen-debug.apk"], timeout=45, check=True)
wait_for_tunnel("10.215.173.1")
probe()
print("Restored DNS from the saved preference before opening Main")
shell("am start -W -n app.dnsleaf/.Main")
time.sleep(1)
tap(dump("restored"), "停止防护")
time.sleep(1)
assert has_text(dump("stopped"), "开启防护")
with open("diagnostics/stopped.png", "wb") as f:
    subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, check=True)
