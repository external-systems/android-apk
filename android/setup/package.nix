# phone-setup: Android's settings for the fleet, over adb (phone-setup.py),
# with the small app that sets the wallpaper.
{
  lib,
  callPackage,
  writeShellApplication,
  android-tools,
  python3,
  # build-apk.nix's version and signing arguments, and androidenv.
  buildArgs,
}: let
  app = callPackage ../build-apk.nix (buildArgs
    // {
      pname = "phone-setup-wallpaper";
      appId = "systems.external.setup";
      appName = "Phone setup";
      description = "Sets the wallpaper for phone-setup";
      javaPackage = "systems.external.setup";
      src = lib.fileset.toSource {
        root = ./.;
        fileset = lib.fileset.unions [./AndroidManifest.xml ./java];
      };
    });
in
  writeShellApplication {
    name = "phone-setup";
    text = ''
      export PHONE_SETUP_APP=${app}/${app.mdmesh.file}
      export PHONE_SETUP_WALLPAPER=${./wallpaper.png}
      : "''${PHONE_SETUP_ADB:=${lib.getExe' android-tools "adb"}}"
      export PHONE_SETUP_ADB
      exec ${lib.getExe python3} ${./phone-setup.py} "$@"
    '';
  }
