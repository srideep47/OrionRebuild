import io,sys; sys.stdout=io.TextIOWrapper(sys.stdout.buffer,encoding="utf-8")
import sys, subprocess, re, xml.etree.ElementTree as ET
import os
D=os.environ.get("ORION_DEVICE","")
def dump():
    subprocess.run(["adb","-s",D,"shell","uiautomator","dump","/sdcard/ui.xml"],capture_output=True)
    x=subprocess.run(["adb","-s",D,"exec-out","cat","/sdcard/ui.xml"],capture_output=True).stdout.decode("utf-8","replace")
    return ET.fromstring(x[x.index("<?xml"):] if "<?xml" in x else x)
def nodes(root):
    for n in root.iter("node"):
        t=n.get("text") or ""; d=n.get("content-desc") or ""
        b=list(map(int,re.findall(r"\d+",n.get("bounds"))))
        yield t,d,b,n.get("clickable")=="true",n.get("class")
cmd=sys.argv[1]
if cmd=="list":
    for t,d,b,c,k in nodes(dump()):
        if t or d: print(("*" if c else " "),repr(t)[:60],"|",repr(d)[:60],b)
elif cmd=="tap":
    want=sys.argv[2]; idx=int(sys.argv[3]) if len(sys.argv)>3 else 0
    hits=[(t,d,b) for t,d,b,c,k in nodes(dump()) if want.lower() in (t+" "+d).lower()]
    exact=[h for h in hits if h[0]==want or h[1]==want]
    hits=exact or hits
    if not hits: print("NOT FOUND",want); sys.exit(1)
    t,d,b=hits[idx]; x=(b[0]+b[2])//2; y=(b[1]+b[3])//2
    subprocess.run(["adb","-s",D,"shell","input","tap",str(x),str(y)]); print("tapped",repr(t or d),x,y)
