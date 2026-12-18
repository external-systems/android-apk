# The demo APK: android-apk.external.systems (this repo's docs site) in the
# locked-down WebView of android/package.nix, signed with the public demo key.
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

    apk = pkgs.callPackage (self + /android/package.nix) {
      inherit (androidPkgs) androidenv;
      pname = "android-apk-demo";
      appId = "systems.external.androidapk";
      appName = "Web app demo";
      startUrl = "https://android-apk.external.systems/";
      # The docs' badge row: images only, so the badges show while a tap on
      # one (a link to GitHub) stays blocked. shields.io serves only badges.
      imageHosts = ["img.shields.io"];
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
  in
    lib.mkIf (system == "x86_64-linux") {
      packages = {
        inherit apk;
        default = apk;
      };
      # CI builds the APK on every PR.
      checks.apk = apk;
    };
}
