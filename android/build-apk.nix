# The steps every APK here shares, without Gradle: aapt2 links the resources,
# javac and d8 compile the code, zipalign and apksigner finish it. The
# Android tools come from nixpkgs' androidenv, so the build needs no Maven
# repository and no network beyond the SDK downloads androidenv pins.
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
  description,
  # AndroidManifest.xml, java/ and res/.
  src,
  # The Java package of the generated R class.
  javaPackage,
  # The launcher icon, an Android vector drawable. Null: the one in res/.
  icon ? null,
  # More values for res/values/config.xml, next to app_name.
  configValues ? "",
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
  targetSdk ? platformVersion,
  # Shell that fails the build when the finished APK breaks a rule of the
  # app. `build/badging` holds what aapt2 reads from it.
  verify ? "",
  passthru ? {},
}: let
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

  configXml = ''
    <?xml version="1.0" encoding="utf-8"?>
    <resources>
        <string name="app_name">${lib.escapeXML appName}</string>
    ${configValues}
    </resources>
  '';
in
  stdenvNoCC.mkDerivation {
    inherit pname src;
    version = versionName;

    nativeBuildInputs = [jdk17_headless zip];

    passAsFile = ["configXml"];
    inherit configXml;

    buildPhase = ''
      runHook preBuild
      export PATH=${buildTools}:$PATH
      mkdir -p build/gen build/classes build/dex res/values
      cp "$configXmlPath" res/values/config.xml
      ${lib.optionalString (icon != null) "cp ${icon} res/drawable/ic_launcher.xml"}

      substituteInPlace AndroidManifest.xml --replace-quiet @appId@ ${appId}

      aapt2 compile --dir res -o build/res.zip
      aapt2 link -o build/base.apk -I ${androidJar} \
        --manifest AndroidManifest.xml \
        --rename-manifest-package ${appId} \
        --custom-package ${javaPackage} \
        --java build/gen \
        --min-sdk-version ${toString minSdk} \
        --target-sdk-version ${toString targetSdk} \
        --version-code ${toString versionCode} \
        --version-name ${lib.escapeShellArg versionName} \
        build/res.zip

      # Java 8 bytecode against android.jar (no lambdas: it has no
      # LambdaMetafactory).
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
      aapt2 dump badging build/${pname}.apk > build/badging
      ${verify}
      runHook postBuild
    '';

    installPhase = ''
      runHook preInstall
      install -Dm644 build/${pname}.apk $out/${pname}.apk
      (cd $out && sha256sum ${pname}.apk > ${pname}.apk.sha256)
      runHook postInstall
    '';

    passthru =
      passthru
      // {
        inherit appId;
        # What scripts/mdmesh-upload.sh reads.
        mdmesh = {
          inherit appId appName versionCode versionName;
          file = "${pname}.apk";
        };
      };

    meta = {
      inherit description;
      platforms = ["x86_64-linux"]; # Google ships the SDK build tools for x86_64 Linux only.
    };
  }
