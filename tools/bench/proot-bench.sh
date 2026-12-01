R=$PWD/files/linux-v1
export LD_LIBRARY_PATH=$R/lib PROOT_LOADER=$R/loader PROOT_LOADER_32=$R/loader32 PROOT_TMP_DIR=$R/tmp
run() { $R/proot --kill-on-exit --link2symlink -0 -r $R/ubuntu -b /dev -b /proc -b /sys -w /root /usr/bin/env -i HOME=/root PATH=/usr/local/bin:/usr/bin:/bin /bin/bash -c "$1"; }
ms() { date +%s%N; }
bench() { s=$(ms); run "$2" >/dev/null 2>&1; e=$(ms); echo "$1 $(( (e-s)/1000000 )) ms"; }
echo "seccomp-support: $(grep -c PROOT_NO_SECCOMP $R/proot)"
for mode in seccomp noseccomp; do
  if [ $mode = noseccomp ]; then export PROOT_NO_SECCOMP=1; else unset PROOT_NO_SECCOMP; fi
  bench "$mode startup" 'true'
  bench "$mode spawn200" 'for i in $(seq 1 200); do /bin/true; done'
  bench "$mode fswalk" 'find /usr/lib /usr/share -maxdepth 4 >/dev/null'
  bench "$mode git50" 'cd /tmp && rm -rf b && mkdir b && cd b && git init -q && for i in $(seq 1 50); do echo $i > f$i; done && git add -A && git -c user.email=a@b -c user.name=a commit -qm x && git status --short >/dev/null'
  bench "$mode python" 'python3 -c "import json; [json.dumps(list(range(100))) for _ in range(20000)]"'
done
s=$(ms); for i in $(seq 1 200); do /system/bin/true; done; e=$(ms); echo "native spawn200 $(( (e-s)/1000000 )) ms"
