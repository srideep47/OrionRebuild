import sys, subprocess
import os
D=os.environ.get("ORION_DEVICE","")
text=sys.argv[1]; enter = len(sys.argv) < 3
# send in chunks of 1 char, escaping for the device shell inside single quotes
for ch in text:
    if ch==" ": arg="%s"
    elif ch=="'": arg="\'"
    else: arg=ch
    if ch=="'":
        subprocess.run(["adb","-s",D,"shell","input text \"'\""])
    else:
        subprocess.run(["adb","-s",D,"shell","input text '"+arg+"'"])
if enter: subprocess.run(["adb","-s",D,"shell","input keyevent 66"])
