#!/usr/bin/env python3
"""Writes one launcher icon and manifest alias per color of the Fuel server. Run it after adding a color there, then build a new APK.

    ./icons.py [folder of the server repository, default ../fuel]
"""
import os
import re
import sys

here = os.path.dirname(os.path.abspath(__file__))
sys.dont_write_bytecode = True
server = sys.argv[1] if len(sys.argv) > 1 else os.path.join(here, "..", "fuel")
if not os.path.exists(os.path.join(server, "app", "colors.py")):
    sys.exit(f"No app/colors.py in {server}. Give the folder of the Fuel server repository.")
sys.path.insert(0, os.path.join(server, "app"))
import colors as COL  # noqa: E402

main = os.path.join(here, "app", "src", "main")
NS = 'xmlns:android="http://schemas.android.com/apk/res/android"'


def write(path, text):
    with open(os.path.join(main, path), "w", encoding="utf-8") as f:
        f.write(text)


alias, values = "", ""
for key, c in COL.ALL.items():
    back, flame = c["icon"]
    default = key == COL.DEFAULT
    end = "" if default else f"_{key}"
    values += f'    <color name="icon_{key}">{back}</color>\n    <color name="flame_{key}">{flame}</color>\n'
    write(f"res/drawable/ic_fg{end}.xml", f'''<vector {NS} android:width="108dp" android:height="108dp" android:viewportWidth="512" android:viewportHeight="512">
    <group android:scaleX="0.6" android:scaleY="0.6" android:pivotX="256" android:pivotY="256">
        <path android:fillColor="@color/flame_{key}" android:pathData="M256,96c-40,56 -96,96 -96,168a96,96 0 0,0 192,0c0,-72 -56,-112 -96,-168z"/>
        <path android:fillColor="@color/icon_{key}" android:pathData="M256,200c-16,24 -40,44 -40,76a40,40 0 0,0 80,0c0,-32 -24,-52 -40,-76z"/>
    </group>
</vector>
''')
    write(f"res/mipmap-anydpi-v26/ic_launcher{end}.xml", f'''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon {NS}>
    <background android:drawable="@color/icon_{key}"/>
    <foreground android:drawable="@drawable/ic_fg{end}"/>
</adaptive-icon>
''')
    # The default keeps the name the launcher icon always had, so it stays on the home screen when the app is updated.
    alias += f'''        <activity-alias
            android:name="{'.MainActivity' if default else '.Icon_' + key}"
            android:enabled="{str(default).lower()}"
            android:exported="true"
            android:icon="@mipmap/ic_launcher{end}"
            android:targetActivity=".HomeActivity">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity-alias>
'''
write("res/values/colors.xml", f'<?xml version="1.0" encoding="utf-8"?>\n<!-- written by icons.py -->\n<resources>\n{values}</resources>\n')
p = os.path.join(main, "AndroidManifest.xml")
with open(p, encoding="utf-8") as f:
    m = f.read()
m, n = re.subn(r"(<!-- icons.py: start -->\n).*?( *<!-- icons.py: end -->)", lambda x: x[1] + alias + x[2], m, flags=re.S)
assert n == 1
with open(p, "w", encoding="utf-8") as f:
    f.write(m)
print(len(COL.ALL), "icons")
