#!/usr/bin/env bash
# mdmesh-upload [--assign CONFIGURATION] [OUTPUT...]
#
# Builds APK outputs of this flake (default: both netsam.com pilots) and
# puts them in the MDMesh app library. --assign also installs them through
# that configuration (its number), on every phone that has it.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

usage="usage: mdmesh-upload [--assign CONFIGURATION] [OUTPUT...]"
assign=()
outputs=()
while (($#)); do
  case $1 in
    --assign)
      [[ ${2:-} =~ ^[0-9]+$ ]] || { echo "$usage" >&2; exit 2; }
      assign=(--assign "$2")
      shift
      ;;
    -h | --help) echo "$usage"; exit 0 ;;
    -*) echo "$usage" >&2; exit 2 ;;
    *) outputs+=("$1") ;;
  esac
  shift
done
((${#outputs[@]})) || outputs=(apk-netsam apk-netsam-dev)

# The version is the commit's: uncommitted changes would go out under the
# version of a build without them.
if [[ -n $(git status --porcelain --untracked-files=no) ]]; then
  echo "mdmesh-upload: commit your changes first" >&2
  exit 1
fi
echo "Building ${outputs[*]} at $(git log -1 --format='%h %s')" >&2

# Built before the password is asked for.
apps=()
for output in "${outputs[@]}"; do
  attr=".#packages.x86_64-linux.$output"
  out=$(nix build --no-link --print-out-paths "$attr")
  apps+=("$(nix eval --json "$attr.mdmesh" | jq -c --arg out "$out" '.path = "\($out)/\(.file)"')")
done

exec varlock run --path ./ -- python3 scripts/mdmesh-upload.py "${assign[@]}" "${apps[@]}"
