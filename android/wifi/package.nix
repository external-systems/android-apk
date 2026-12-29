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
    # networks for the whole phone (WifiActivity.java).
    targetSdk = 28;
    verify = ''
      if ! grep -qx "targetSdkVersion:'28'" build/badging; then
        echo "the Wi-Fi app must target SDK 28: newer apps cannot join networks" >&2
        exit 1
      fi
      if grep "android.permission.INTERNET'" build/badging; then
        echo "the Wi-Fi app sees passwords: it gets no INTERNET permission" >&2
        exit 1
      fi
    '';
  })
