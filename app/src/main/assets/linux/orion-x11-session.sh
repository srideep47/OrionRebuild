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
if [[ "${ORION_SCALE:-1}" -gt 1 ]]; then
    # Each toolkit has its own word for it.
    export GDK_SCALE=$ORION_SCALE QT_SCALE_FACTOR=$ORION_SCALE XCURSOR_SIZE=$((24 * ORION_SCALE))
fi
if [[ -z "${ORION_OWN_WINDOWS:-}" && "$*" != *ORION_OWN_WINDOWS=1* ]] && command -v openbox >/dev/null; then
    # One program fills its Orion window. Orion draws the title bar, so Linux does not draw a second one.
    config=$(mktemp)
    printf '%s' '<openbox_config xmlns="http://openbox.org/3.4/rc"><applications><application type="normal"><decor>no</decor><maximized>yes</maximized></application></applications></openbox_config>' > "$config"
    # A window that opens while openbox is still starting can be missed and stay invisible. Wait until it is ready.
    ready=$(mktemp -u)
    openbox --sm-disable --config-file "$config" --startup "touch $ready" &
    wm_pid=$!
    for _ in {1..60}; do
        if [[ -e "$ready" ]] || ! kill -0 "$wm_pid" 2>/dev/null; then break; fi
        sleep 0.1
    done
    rm -f -- "$ready"
    sleep 0.3
fi
if command -v dbus-run-session >/dev/null && [[ -z "${DBUS_SESSION_BUS_ADDRESS:-}" ]]; then
    dbus-run-session -- "$@"
else
    "$@"
fi
