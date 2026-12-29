# A locked-down WebView APK for one site: what is particular to it. The
# build steps and the other arguments (pname, appId, icon, version, signing)
# are build-apk.nix's.
{
  lib,
  callPackage,
  appName,
  startUrl,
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
  ...
} @ args: let
  startMatch = builtins.match "https://([^/:?#]+).*" startUrl;
  startHost =
    if startMatch == null
    then throw "android/package.nix: startUrl must be an https URL, got ${startUrl}"
    else lib.head startMatch;
  hosts = lib.unique ([startHost] ++ allowedHosts);

  stringArray = name: items: ''
    <string-array name="${name}">
    ${lib.concatMapStrings (i: "    <item>${lib.escapeXML i}</item>\n") items}</string-array>
  '';
in
  callPackage ./build-apk.nix (removeAttrs args [
      "lib"
      "callPackage"
      "startUrl"
      "allowedHosts"
      "allowedDomains"
      "imageHosts"
      "anyResources"
      "newPhotosOnly"
      "openLinks"
    ]
    // {
      description = "${appName}: ${startUrl} in a locked-down Android WebView";
      javaPackage = "systems.external.webapk";
      src = lib.fileset.toSource {
        root = ./.;
        fileset = lib.fileset.unions [./AndroidManifest.xml ./java ./res];
      };
      # The per-app values MainActivity reads.
      configValues = ''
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
      '';
      passthru = {
        inherit allowedDomains anyResources hosts imageHosts newPhotosOnly openLinks startUrl;
      };
    })
