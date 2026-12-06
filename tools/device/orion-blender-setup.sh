#!/usr/bin/env bash
set -euo pipefail
umask 077

# Run inside Orion's Ubuntu ARM64 terminal. Ubuntu APT verifies signed packages.
project=${1:-'/root/Projects/real project 1'}
[[ $(dpkg --print-architecture) == arm64 ]]
mkdir -p "$project" "$HOME/.local/state/orion-blender" "$HOME/.local/bin"
exec > >(tee -a "$HOME/.local/state/orion-blender/setup.log") 2>&1

export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install -y --no-install-recommends blender:arm64 tigervnc-standalone-server openbox \
    libgl1-mesa-dri mesa-utils x11-utils librsvg2-bin

blender --version | sed -n '1,5p'
readelf -h /usr/bin/blender | sed -n '/Machine:/p'

blender --background --factory-startup --python-exit-code 1 --python-expr '
from pathlib import Path
import bpy
config = Path(bpy.utils.user_resource("CONFIG", create=True)) / "userpref.blend"
if not config.exists():
    bpy.context.preferences.view.ui_scale = 1.15
    bpy.context.preferences.view.show_splash = False
    bpy.ops.wm.save_userpref()
'

icon_dir="$HOME/.local/share/icons/hicolor/192x192/apps"
mkdir -p "$icon_dir" "$HOME/.local/share/applications"
icon_svg=$(dpkg -L blender blender-data | sed -n '/\/blender\.svg$/p' | head -n 1)
if [[ -n "$icon_svg" ]]; then
    rsvg-convert -w 192 -h 192 -a "$icon_svg" -o "$icon_dir/blender.png"
else
    icon_png=$(dpkg -L blender blender-data | sed -n '/\/blender\.png$/p' | head -n 1)
    [[ -n "$icon_png" ]]
    cp "$icon_png" "$icon_dir/blender.png"
fi

cat > "$HOME/.local/bin/orion-blender" <<'EOF'
#!/usr/bin/env bash
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=3
exec /usr/bin/blender --window-fullscreen -t 3 "$@"
EOF
chmod 700 "$HOME/.local/bin/orion-blender"

launcher="$HOME/.local/share/applications/org.blender.Blender.desktop"
cat > "$launcher.tmp" <<'EOF'
[Desktop Entry]
Type=Application
Name=Blender
Comment=3D modeling, animation, and rendering
Exec=/root/.local/bin/orion-blender
Icon=blender
Terminal=false
Categories=Graphics;3DGraphics;
X-Orion-Graphical=true
EOF
mv -f "$launcher.tmp" "$launcher"
printf 'Installed Blender and registered its Orion launcher.\n'

if [[ ! -e "$project/blender" ]]; then
    git clone --depth 1 --branch v4.0.2 https://github.com/blender/blender.git "$project/blender"
fi
git -C "$project/blender" rev-parse HEAD
