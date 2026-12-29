# The Wi-Fi app: joins networks without showing Android's Settings. The
# other arguments (appId, version, signing) are build-apk.nix's.
{
  lib,
  callPackage,
  ...
} @ args:
callPackage ../build-apk.nix (removeAttrs args ["lib" "callPackage"]
  // {
    description = "Joins Wi-Fi networks from a kiosk, without Android's Settings";
    javaPackage = "systems.external.wifi";
    src = lib.fileset.toSource {
      root = ./.;
      fileset = lib.fileset.unions [./AndroidManifest.xml ./java ./res];
    };
    # Android 9. From 29 on, Android ignores an app that saves and joins
    # networks for the whole phone (WifiActivity.java): do not raise it.
    targetSdk = 28;
  })
