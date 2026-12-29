#!/usr/bin/env bash
# mdmesh-upload [--assign CONFIGURATION] [APP...]
#
# Builds the named apps of this flake and puts them in the MDMesh app
# library. With no name it asks which, or takes netsam when there is nobody
# to ask. --assign also installs them through that configuration (its
# number), on every phone that has it.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

usage="usage: mdmesh-upload [--assign CONFIGURATION] [APP...]
apps:
  netsam      Netsam, bfsapps.netsam.com (the default)
  netsam-dev  BFS Dev, bfsdev.netsam.com
  wifi        Wi-Fi, joins networks from a kiosk
  all         all three"
assign=()
names=()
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
    *) names+=("$1") ;;
  esac
  shift
done

if ((!${#names[@]})); then
  names=(netsam)
  if [[ -t 0 && -t 2 ]]; then
    cat >&2 <<'MENU'
Which app?
  1) Netsam   bfsapps.netsam.com
  2) BFS Dev  bfsdev.netsam.com
  3) Wi-Fi    joins networks from a kiosk
  4) all
MENU
    read -rp "Number [1]: " choice
    case $choice in
      "" | 1) ;;
      2) names=(netsam-dev) ;;
      3) names=(wifi) ;;
      4) names=(all) ;;
      *) echo "mdmesh-upload: no app $choice, nothing uploaded" >&2; exit 2 ;;
    esac
  fi
fi
for name in "${names[@]}"; do
  case $name in
    netsam | netsam-dev | wifi) outputs+=("apk-$name") ;;
    all) outputs+=(apk-netsam apk-netsam-dev apk-wifi) ;;
    *) echo "mdmesh-upload: no app $name" >&2; echo "$usage" >&2; exit 2 ;;
  esac
done
# An app named twice goes up once.
mapfile -t outputs < <(printf '%s\n' "${outputs[@]}" | sort -u)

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
