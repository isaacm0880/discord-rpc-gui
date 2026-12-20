#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")"

if [[ "$(uname -s)" != Linux || "$(uname -m)" != x86_64 ]]; then
    echo "Build the AppImage on x86-64 Linux to match the bundled Discord IPC sidecar." >&2
    exit 1
fi

./gradlew createDistributable

output_dir="$PWD/build/appimage"
mkdir -p "$output_dir"
work_dir=$(mktemp -d)
trap 'rm -rf -- "$work_dir"' EXIT

appdir="$work_dir/DiscordRPCGUI.AppDir"
mkdir -p "$appdir/usr"
cp -a build/compose/binaries/main/app/DiscordRPCGUI/. "$appdir/usr/"
install -m 644 src/desktopMain/resources/logo.png "$appdir/discord-rpc-gui.png"
ln -s discord-rpc-gui.png "$appdir/.DirIcon"

cat > "$appdir/discord-rpc-gui.desktop" <<'DESKTOP'
[Desktop Entry]
Type=Application
Name=Discord RPC GUI
Comment=Configure Discord Rich Presence
Exec=DiscordRPCGUI
Icon=discord-rpc-gui
Terminal=false
Categories=Utility;
DESKTOP

cat > "$appdir/AppRun" <<'APPRUN'
#!/usr/bin/env bash
set -euo pipefail
cd -- "${APPDIR:-$(dirname -- "$0")}"
export _JAVA_AWT_WM_NONREPARENTING=1
exec "$PWD/usr/bin/DiscordRPCGUI" "$@"
APPRUN
chmod +x "$appdir/AppRun"

appimagetool="$work_dir/appimagetool.AppImage"
curl --fail --location --retry 3 --silent --show-error \
    https://github.com/AppImage/appimagetool/releases/download/1.9.1/appimagetool-x86_64.AppImage \
    --output "$appimagetool"
printf '%s  %s\n' ed4ce84f0d9caff66f50bcca6ff6f35aae54ce8135408b3fa33abfc3cb384eb0 "$appimagetool" |
    sha256sum --check --status
chmod +x "$appimagetool"

filename="DiscordRPCGUI-x86_64.AppImage"
ARCH=x86_64 APPIMAGE_EXTRACT_AND_RUN=1 "$appimagetool" "$appdir" "$work_dir/$filename"
mv -f -- "$work_dir/$filename" "$output_dir/$filename"
printf 'Built %s\n' "$output_dir/$filename"
