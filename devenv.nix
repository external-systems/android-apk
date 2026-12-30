# This repo's additions to the org shell (org-pkgs/devenv): the emulator
# tests and the live MDMesh server.
{
  inputs,
  lib,
  pkgs,
  ...
}: let
  inherit (inputs.org-pkgs.packages.${pkgs.stdenv.hostPlatform.system}) varlock;
in {
  scripts = {
    apk-test = {
      exec = ''exec nix run "$DEVENV_ROOT#apk-test" -- "$@"'';
      description = "apk-test [web|wifi|setup]: the apps in an Android emulator, locked in a kiosk (KVM; a few minutes)";
    };
    mdmesh-api = {
      exec = ''
        # The mdmesh skill's script, from the clone of the skills repo.
        script="''${MDMESH_API:-$HOME/external-systems/skills/skills/mdmesh/scripts/mdmesh-api.py}"
        if [ ! -f "$script" ]; then
          echo "mdmesh-api: no $script: clone external-systems/skills there" >&2
          exit 1
        fi
        case "''${1:-}" in
          "" | -h | --help) exec ${lib.getExe pkgs.python3} "$script" --help ;;
        esac
        exec ${lib.getExe varlock} run --path "$DEVENV_ROOT/" -- ${lib.getExe pkgs.python3} "$script" "$@"
      '';
      description = "mdmesh-api <command>: one call to the live MDMesh server (1Password asks once)";
    };
    mdmesh-status = {
      exec = ''exec mdmesh-api status "''${1:-4}"'';
      description = "mdmesh-status [CONFIGURATION]: read only: check-ins, installs and kiosk apps (default: 4, Test v1)";
    };
    mdmesh-upload = {
      exec = ''
        export PATH="${lib.makeBinPath [
          varlock
          pkgs.git
          pkgs.jq
          pkgs.python3
        ]}:$PATH"
        exec bash "$DEVENV_ROOT/scripts/mdmesh-upload.sh" "$@"
      '';
      description = "mdmesh-upload [--assign CONFIGURATION] [netsam|netsam-dev|wifi|all]: build the app (default: netsam) and put it in the MDMesh library";
    };
    phone-setup = {
      exec = ''exec nix run "$DEVENV_ROOT#phone-setup" -- "$@"'';
      description = "phone-setup [--check]: the fleet's Android settings on the phones connected over USB or Wi-Fi";
    };
  };
}
