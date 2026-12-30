# The APKs, signed with the public demo key. Each is one site in the
# locked-down WebView of android/package.nix: `apk` (the demo, this repo's
# docs site), `apk-netsam` (a pilot for bfsapps.netsam.com) and
# `apk-netsam-dev` (the same for bfsdev.netsam.com). `apk-wifi` is no site:
# it lets a kiosk's user join a Wi-Fi network (android/wifi). `phone-setup`
# is a command for this computer: a phone's Android settings (android/setup).
{
  inputs,
  lib,
  self,
  ...
}: {
  perSystem = {
    pkgs,
    system,
    ...
  }: let
    # androidenv is unfree and asks for Google's Android SDK license. The
    # same nixpkgs input, instantiated once more with a config that accepts
    # that license and allows androidenv's packages and nothing else.
    androidPkgs = import inputs.nixpkgs {
      inherit system;
      config = {
        android_sdk.accept_license = true;
        allowUnfreePredicate = pkg: (pkg.meta.homepage or null) == "https://developer.android.com/tools";
      };
    };

    # What every APK here shares: the version and the demo key.
    buildArgs = {
      # Each commit is newer than the last, so MDMesh and Android take a
      # new build as an update. Fits Android's int32 until 2038.
      versionCode = lib.max 1 self.lastModified;
      versionName = "${self.lastModifiedDate}-${self.shortRev or self.dirtyShortRev or "dirty"}";
      # PUBLIC demo key, committed on purpose: anyone can sign an "update"
      # with it. A real app gets its own key from 1Password (varlock).
      keystore = self + /android/signing/demo-only.p12;
      keystorePassword = "android-apk-demo";
      keyAlias = "demo";
    };
    mkApkFrom = package: args:
      pkgs.callPackage package (buildArgs // {inherit (androidPkgs) androidenv;} // args);

    mkApk = mkApkFrom (self + /android/package.nix);

    apk = mkApk {
      pname = "android-apk-demo";
      appId = "systems.external.androidapk";
      appName = "Web app demo";
      startUrl = "https://android-apk.external.systems/";
      # The docs' badge row: images only, so the badges show while a tap on
      # one (a link to GitHub) stays blocked. shields.io serves only badges.
      imageHosts = ["img.shields.io"];
    };

    # Pilots, signed with the demo key (owner's decision): give each its own
    # key before real use. Phones must then uninstall the pilot first.
    mkNetsamApk = args:
      mkApk ({
          allowedDomains = ["netsam.com"];
          # The login page's badge scanner comes from unpkg.com, and the pages
          # behind the login may need hosts nobody has listed (owner's decision).
          anyResources = true;
          # Photos are taken on the spot, never picked (owner's decision).
          newPhotosOnly = true;
          # Only the basics are locked down: no address bar, and the app starts
          # on the site (owner's decision).
          openLinks = true;
        }
        // args);

    apk-netsam = mkNetsamApk {
      pname = "netsam-bfsapps";
      appId = "com.netsam.bfsapps";
      appName = "Netsam";
      icon = self + /android/icons/netsam.xml;
      startUrl = "https://bfsapps.netsam.com/bfslogin";
    };

    apk-netsam-dev = mkNetsamApk {
      pname = "netsam-bfsdev";
      appId = "com.netsam.bfsdev";
      appName = "BFS Dev";
      # On a dark square: both apps can sit side by side in a kiosk.
      icon = pkgs.writeText "netsam-dev.xml" (builtins.replaceStrings [''fillColor="#FFFFFF"''] [''fillColor="#1F2430"''] (builtins.readFile (self + /android/icons/netsam.xml)));
      startUrl = "https://bfsdev.netsam.com/bfslogin";
    };

    apk-wifi = mkApkFrom (self + /android/wifi/package.nix) {
      pname = "kiosk-wifi";
      appId = "systems.external.wifi";
      appName = "Wi-Fi";
    };

    phone-setup = pkgs.callPackage (self + /android/setup/package.nix) {
      buildArgs = buildArgs // {inherit (androidPkgs) androidenv;};
    };

    # `apk-test`, in legacyPackages: neither `check` nor a build of all
    # packages should fetch an emulator.
    apk-test = pkgs.callPackage (self + /android/test/package.nix) {
      inherit (androidPkgs) androidenv;
      inherit buildArgs phone-setup;
      apks = {
        # The Netsam options on a site of ours: tests leave the live one alone.
        web = mkNetsamApk {
          pname = "web-test";
          appId = "systems.external.androidapk.test";
          appName = "Web app test";
          startUrl = "https://android-apk.external.systems/";
        };
        wifi = apk-wifi;
      };
    };
  in
    lib.mkIf (system == "x86_64-linux") {
      packages = {
        inherit apk apk-netsam apk-netsam-dev apk-wifi phone-setup;
        default = apk;
      };
      legacyPackages = {inherit apk-test;};
      # `check` builds all of them before every push.
      checks = {inherit apk apk-netsam apk-netsam-dev apk-wifi phone-setup;};
    };
}
