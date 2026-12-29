# This repo's additions to the org shell (org-pkgs/devenv): the upload of
# the netsam.com APKs to MDMesh.
{
  inputs,
  pkgs,
  ...
}: {
  scripts.mdmesh-upload = {
    exec = ''
      export PATH="${pkgs.lib.makeBinPath [
        inputs.org-pkgs.packages.${pkgs.stdenv.hostPlatform.system}.varlock
        pkgs.git
        pkgs.jq
        pkgs.python3
      ]}:$PATH"
      exec bash "$DEVENV_ROOT/scripts/mdmesh-upload.sh" "$@"
    '';
    description = "mdmesh-upload [--assign CONFIGURATION] [netsam|netsam-dev|wifi|all]: build the app (default: netsam) and put it in the MDMesh library";
  };
}
