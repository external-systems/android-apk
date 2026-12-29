# A locked-down WebView APK for one site, built without Gradle: aapt2 links
# the resources, javac and d8 compile the code, zipalign and
# apksigner finish it. The Android tools come from nixpkgs' androidenv, so
# the build needs no Maven repository and no network beyond the SDK
# downloads androidenv pins.
{
  lib,
  stdenvNoCC,
  androidenv,
  jdk17_headless,
  zip,
  # The app.
  pname,
  appId,
  appName,
  startUrl,
  # The launcher icon, an Android vector drawable. Null: the demo's.
  icon ? null,
  allowedHosts ? [],
  # Whole domains: the domain itself and every subdomain.
  allowedDomains ? [],
  # Hosts the allowed pages may embed images from (badges, say). Images
  # only: a link or a frame to them stays blocked.
  imageHosts ? [],
  # Let the allowed pages load scripts, fonts, data and frames from any https
  # host. The page itself still never leaves the allowed hosts and domains.
  anyResources ? false,
  # A file input for images only takes a new photo from the camera, never an
  # old one. Other file inputs open the file picker.
  newPhotosOnly ? false,
  # Links lead to any https site, not only the allowed hosts and domains.
  # The camera stays with those. Google Maps links open the Google Maps app
  # when the phone allows it.
  openLinks ? false,
  versionCode,
  versionName,
  # Signing: an Android update must carry the first install's signature.
  keystore,
  keystorePassword,
  keyAlias,
  # SDK levels: minSdk 24 is Android 7, the oldest MDMesh supports.
  platformVersion ? "35",
  buildToolsVersion ? "35.0.0",
  minSdk ? 24,
}: let
  startMatch = builtins.match "https://([^/:?#]+).*" startUrl;
  startHost =
    if startMatch == null
    then throw "android/package.nix: startUrl must be an https URL, got ${startUrl}"
    else lib.head startMatch;
  hosts = lib.unique ([startHost] ++ allowedHosts);

  android = androidenv.composeAndroidPackages {
    platformVersions = [platformVersion];
    buildToolsVersions = [buildToolsVersion];
    includeEmulator = false;
    includeSystemImages = false;
    includeNDK = false;
    includeCmake = false;
  };
  buildTools = "${lib.head android.build-tools}/libexec/android-sdk/build-tools/${buildToolsVersion}";
  androidJar = "${lib.head android.platforms}/libexec/android-sdk/platforms/android-${platformVersion}/android.jar";

  stringArray = name: items: ''
    <string-array name="${name}">
    ${lib.concatMapStrings (i: "    <item>${lib.escapeXML i}</item>\n") items}</string-array>
  '';

  # The per-app values MainActivity reads.
  configXml = ''
    <?xml version="1.0" encoding="utf-8"?>
    <resources>
        <string name="app_name">${lib.escapeXML appName}</string>
        <string name="start_url">${lib.escapeXML startUrl}</string>
    ${stringArray "allowed_hosts" hosts}
    ${stringArray "allowed_domains" allowedDomains}
    ${stringArray "image_hosts" imageHosts}
        <bool name="any_resources">${lib.boolToString anyResources}</bool>
        <bool name="open_links">${lib.boolToString openLinks}</bool>
        <bool name="new_photos_only">${lib.boolToString newPhotosOnly}</bool>
        <string name="blocked_page">Blocked: %1$s is outside this app</string>
        <string name="blocked_download">Downloads are turned off in this app</string>
        <string name="blocked_picker">No file picker is allowed on this device</string>
        <string name="blocked_camera">The camera is not allowed on this device</string>
        <string name="take_photo">Take photo</string>
        <string name="choose_file">Choose a file</string>
    </resources>
  '';
in
  stdenvNoCC.mkDerivation {
    inherit pname;
    version = versionName;

    src = lib.fileset.toSource {
      root = ./.;
      fileset = lib.fileset.unions [./AndroidManifest.xml ./java ./res];
    };

    nativeBuildInputs = [jdk17_headless zip];

    passAsFile = ["configXml"];
    inherit configXml;

    buildPhase = ''
      runHook preBuild
      export PATH=${buildTools}:$PATH
      mkdir -p build/gen build/classes build/dex res/values
      cp "$configXmlPath" res/values/config.xml
      ${lib.optionalString (icon != null) "cp ${icon} res/drawable/ic_launcher.xml"}

      substituteInPlace AndroidManifest.xml --replace-fail @appId@ ${appId}

      aapt2 compile --dir res -o build/res.zip
      aapt2 link -o build/base.apk -I ${androidJar} \
        --manifest AndroidManifest.xml \
        --rename-manifest-package ${appId} \
        --custom-package systems.external.webapk \
        --java build/gen \
        --min-sdk-version ${toString minSdk} \
        --target-sdk-version ${platformVersion} \
        --version-code ${toString versionCode} \
        --version-name ${lib.escapeShellArg versionName} \
        build/res.zip

      # Java 8 bytecode against android.jar (no lambdas: MainActivity.java).
      javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
        -bootclasspath ${androidJar} -d build/classes \
        $(find java build/gen -name '*.java')
      d8 --release --min-api ${toString minSdk} --lib ${androidJar} \
        --output build/dex $(find build/classes -name '*.class')

      # Fixed timestamps keep the zip reproducible.
      touch -d @1 build/dex/classes.dex
      (cd build/dex && zip -X -q ../base.apk classes.dex)
      zipalign -p -f 4 build/base.apk build/aligned.apk
      apksigner sign --ks ${keystore} --ks-pass pass:${keystorePassword} \
        --ks-key-alias ${keyAlias} --out build/${pname}.apk build/aligned.apk
      apksigner verify build/${pname}.apk
      runHook postBuild
    '';

    installPhase = ''
      runHook preInstall
      install -Dm644 build/${pname}.apk $out/${pname}.apk
      (cd $out && sha256sum ${pname}.apk > ${pname}.apk.sha256)
      runHook postInstall
    '';

    passthru = {
      inherit allowedDomains anyResources appId hosts imageHosts newPhotosOnly openLinks startUrl;
      # What scripts/mdmesh-upload.sh reads.
      mdmesh = {
        inherit appId appName versionCode versionName;
        file = "${pname}.apk";
      };
    };

    meta = {
      description = "${appName}: ${startUrl} in a locked-down Android WebView";
      platforms = ["x86_64-linux"]; # Google ships the SDK build tools for x86_64 Linux only.
    };
  }
