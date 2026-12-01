R=$PWD/files/linux-v1
export LD_LIBRARY_PATH=$R/lib PROOT_LOADER=$R/loader PROOT_LOADER_32=$R/loader32 PROOT_TMP_DIR=$R/tmp
# Android's toybox time uses CLOCK_MONOTONIC and works in the application's SELinux domain.
timed() {
  label=$1
  shift
  if ! report=$(/system/bin/toybox time -p "$@" 2>&1 >/dev/null); then
    printf '%s failed\n%s\n' "$label" "$report" >&2
    exit 1
  fi
  elapsed=$(printf '%s\n' "$report" | awk '$1 == "real" { seconds = $2 }
    END { if (seconds !~ /^[0-9]+[.][0-9]+$/) exit 1; printf "%.0f", seconds * 1000 }') || exit 1
  printf '%s %s ms\n' "$label" "$elapsed"
}
bench() {
  timed "$1" "$R/proot" --kill-on-exit --link2symlink -0 -r "$R/ubuntu" -b /dev -b /proc -b /sys -w /root \
    /usr/bin/env -i HOME=/root PATH=/usr/local/bin:/usr/bin:/bin /bin/bash -c "$2"
}
echo "clock: toybox time (CLOCK_MONOTONIC, rounded to 1 ms)"
echo "seccomp-support: $(grep -c PROOT_NO_SECCOMP $R/proot)"
for mode in seccomp noseccomp; do
  if [ $mode = noseccomp ]; then export PROOT_NO_SECCOMP=1; else unset PROOT_NO_SECCOMP; fi
  bench "$mode startup" 'true'
  bench "$mode spawn200" 'for i in $(seq 1 200); do /bin/true; done'
  bench "$mode fswalk" 'find /usr/lib /usr/share -maxdepth 4 >/dev/null'
  bench "$mode git50" 'work=$(mktemp -d /tmp/orion-bench.XXXXXXXX) && cd "$work" && git init -q && for i in $(seq 1 50); do echo $i > f$i; done && git add -A && git -c user.email=a@b -c user.name=a commit -qm x && git status --short >/dev/null'
  bench "$mode python" 'python3 -c "import json; [json.dumps(list(range(100))) for _ in range(20000)]"'
done
timed "native spawn200" /system/bin/sh -c 'for i in $(seq 1 200); do /system/bin/true || exit 1; done'
