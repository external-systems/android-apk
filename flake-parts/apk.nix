# The APKs, each one site in the locked-down WebView of android/package.nix,
# signed with the public demo key: `apk` (the demo, this repo's docs site) and
# `apk-netsam` (a pilot for bfsapps.netsam.com).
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

    # What every APK here shares: the build tools, the version, the demo key.
    mkApk = args:
      pkgs.callPackage (self + /android/package.nix) ({
          inherit (androidPkgs) androidenv;
          # Each commit is newer than the last, so MDMesh and Android take a
          # new build as an update. Fits Android's int32 until 2038.
          versionCode = lib.max 1 self.lastModified;
          versionName = "${self.lastModifiedDate}-${self.shortRev or self.dirtyShortRev or "dirty"}";
          # PUBLIC demo key, committed on purpose: anyone can sign an "update"
          # with it. A real app gets its own key from 1Password (varlock).
          keystore = self + /android/signing/demo-only.p12;
          keystorePassword = "android-apk-demo";
          keyAlias = "demo";
        }
        // args);

    apk = mkApk {
      pname = "android-apk-demo";
      appId = "systems.external.androidapk";
      appName = "Web app demo";
      startUrl = "https://android-apk.external.systems/";
      # The docs' badge row: images only, so the badges show while a tap on
      # one (a link to GitHub) stays blocked. shields.io serves only badges.
      imageHosts = ["img.shields.io"];
    };

    # A pilot, signed with the demo key (owner's decision): give it its own
    # key before real use. Phones must then uninstall the pilot first.
    apk-netsam = mkApk {
      pname = "netsam-bfsapps";
      appId = "com.netsam.bfsapps";
      appName = "BFS Apps";
      icon = self + /android/icons/bfs.xml;
      startUrl = "https://bfsapps.netsam.com/bfslogin";
      allowedDomains = ["netsam.com"];
      # The login page's badge scanner comes from unpkg.com, and the pages
      # behind the login may need hosts nobody has listed (owner's decision).
      anyResources = true;
    };
  in
    lib.mkIf (system == "x86_64-linux") {
      packages = {
        inherit apk apk-netsam;
        default = apk;
      };
      # `check` builds both APKs before every push.
      checks = {inherit apk apk-netsam;};
    };
}
