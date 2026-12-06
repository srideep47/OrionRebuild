set -euo pipefail

socket=$1
geometry=$2
shift 2
display_file=$(mktemp)
xvnc_pid=
wm_pid=

cleanup() {
    if [[ -n "$wm_pid" ]]; then kill "$wm_pid" 2>/dev/null || true; fi
    if [[ -n "$xvnc_pid" ]]; then kill "$xvnc_pid" 2>/dev/null || true; fi
    rm -f -- "$display_file" "$socket"
}
trap cleanup EXIT

Xtigervnc -displayfd 3 -geometry "$geometry" -depth 24 -nolisten tcp \
    -rfbport -1 -rfbunixpath "$socket" -rfbunixmode 0600 -SecurityTypes None \
    -desktop "Orion Linux app" 3> "$display_file" &
xvnc_pid=$!

for _ in {1..100}; do
    if [[ -s "$display_file" && -S "$socket" ]]; then break; fi
    if ! kill -0 "$xvnc_pid" 2>/dev/null; then
        printf 'The Orion X11 display could not start.\n' >&2
        exit 1
    fi
    sleep 0.15
done
if [[ ! -s "$display_file" || ! -S "$socket" ]]; then
    printf 'The Orion X11 display did not become ready.\n' >&2
    exit 1
fi

export DISPLAY=":$(cat "$display_file")"
export XDG_SESSION_TYPE=x11
if command -v openbox >/dev/null; then
    openbox --sm-disable &
    wm_pid=$!
fi
"$@"
