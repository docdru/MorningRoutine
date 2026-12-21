"""Tap a UI element by its text via adb + uiautomator. Usage: tap.py TEXT [--scroll N] [--long]"""
import re, subprocess, sys, time, xml.etree.ElementTree as ET

def dump():
    subprocess.run(["adb", "shell", "uiautomator", "dump", "/sdcard/ui.xml"], capture_output=True)
    out = subprocess.run(["adb", "shell", "cat", "/sdcard/ui.xml"], capture_output=True, text=True).stdout
    return ET.fromstring(out[out.index("<?xml"):]) if "<?xml" in out else None

def find(text):
    root = dump()
    if root is None:
        return None
    for n in root.iter("node"):
        if n.get("text") == text or n.get("content-desc") == text:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
            return (x1 + x2) // 2, (y1 + y2) // 2
    return None

text = sys.argv[1]
scrolls = int(sys.argv[sys.argv.index("--scroll") + 1]) if "--scroll" in sys.argv else 0
for i in range(scrolls + 1):
    p = find(text)
    if p:
        print(f"tap {text!r} at {p}")
        subprocess.run(["adb", "shell", "input", "tap", str(p[0]), str(p[1])])
        time.sleep(1.5)
        sys.exit(0)
    # scroll the right-hand settings column up
    subprocess.run(["adb", "shell", "input", "swipe", "1400", "1300", "1400", "500", "400"])
    time.sleep(1)
print(f"NOT FOUND: {text!r}")
root = dump()
if root is not None:
    print([n.get("text") for n in root.iter("node") if n.get("text")])
sys.exit(1)
