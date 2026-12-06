#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
launcher="build/compose/binaries/main/app/DiscordRPCGUI/bin/DiscordRPCGUI"

case "${1:-}" in
    --help)
        printf 'Usage: %s [--rebuild]\n' "$0"
        exit 0
        ;;
    --rebuild)
        shift
        echo "Rebuilding Discord RPC GUI..."
        ./gradlew createDistributable
        ;;
    *)
        if [[ ! -x "$launcher" ]]; then
            echo "Building Discord RPC GUI for the first launch..."
            ./gradlew createDistributable
        fi
        ;;
esac

export _JAVA_AWT_WM_NONREPARENTING=1
exec "$launcher" "$@"
