# apk-test: the APKs in an Android emulator, locked in a kiosk (apk-test.py
# says what is tested). Run by hand, never in `checks`: it needs KVM and the
# internet.
{
  lib,
  callPackage,
  androidenv,
  writeShellApplication,
  python3,
  # The APKs under test: {web, wifi}.
  apks,
  phone-setup,
  # build-apk.nix's version and signing arguments.
  buildArgs,
}: let
  # The Android version of the phones.
  platformVersion = "36";
  sdk =
    (androidenv.composeAndroidPackages {
      platformVersions = [platformVersion];
      # The one the APKs are built with: no second download.
      buildToolsVersions = ["35.0.0"];
      includeEmulator = true;
      includeSystemImages = true;
      systemImageTypes = ["google_apis"];
      abiVersions = ["x86_64"];
      includeNDK = false;
      includeCmake = false;
    }).androidsdk;

  kiosk = callPackage ../build-apk.nix (buildArgs
    // {
      inherit androidenv;
      pname = "kiosk-test";
      appId = "systems.external.kiosktest";
      appName = "Kiosk test";
      description = "Device owner that locks the emulator to one app";
      javaPackage = "systems.external.kiosktest";
      minSdk = 28;
      src = lib.fileset.toSource {
        root = ./kiosk;
        fileset = lib.fileset.unions [./kiosk/AndroidManifest.xml ./kiosk/java ./kiosk/res];
      };
    });

  apkPath = apk: "${apk}/${apk.mdmesh.file}";
in
  writeShellApplication {
    name = "apk-test";
    runtimeInputs = [phone-setup python3];
    text = ''
      export APK_TEST_SDK=${sdk}/libexec/android-sdk
      export APK_TEST_IMAGE=system-images/android-${platformVersion}/google_apis/x86_64
      export APK_TEST_KIOSK=${apkPath kiosk}
      export APK_TEST_WEB=${apkPath apks.web}
      export APK_TEST_WIFI=${apkPath apks.wifi}
      exec python3 ${./apk-test.py} "$@"
    '';
  }
