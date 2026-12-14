"""Check the actual DEX because host-side Android tests run JVM bytecode before D8."""
import re
import subprocess
import sys

dexdump, apk = sys.argv[1:]
prefix = "Lcom/cosmerearchives/androidimageeditor/CylinderView"
in_view = False
compares_floats = False
bad_cast = False
with subprocess.Popen([dexdump, "-d", apk], stdout=subprocess.PIPE,
                      text=True, errors="replace") as process:
    for line in process.stdout:
        if "Class descriptor  :" in line:
            in_view = ("'" + prefix + ";") in line or ("'" + prefix + "$") in line
        elif in_view:
            compares_floats |= "Ljava/lang/Float;.compare:(FF)I" in line
            bad_cast |= bool(re.search(r"check-cast .*Ljava/lang/Double;", line))
    if process.wait():
        sys.exit("Could not inspect release DEX")
if bad_cast:
    sys.exit("Explore DEX casts Float panel distances to Double")
if not compares_floats:
    sys.exit("Could not verify the Float comparator in the Explore DEX")
print("Explore APK uses Float panel distances without a Double cast")
