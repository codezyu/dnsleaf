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
    tap(dump(name + "-home"), "配色")
    choices = dump(name + "-picker")
    tap(choices, title, "content-desc")
    time.sleep(1)
    page = dump(name)
    assert any(node.get("text") == "停止防护" for node in ET.parse(page).iter("node"))
    with open("diagnostics/" + name + ".png", "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, check=True)

theme("night", "深海冰蓝")
theme("ocean", "鲸蓝")
