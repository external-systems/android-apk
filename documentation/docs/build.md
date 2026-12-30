# Build and deploy

## Build the APK

```sh
nix build .#apk
ls result/
# android-apk-demo.apk  android-apk-demo.apk.sha256
```

`x86_64-linux` only: Google ships the Android build tools for x86_64
Linux, so there is no `aarch64-linux` APK. `nix flake check` builds it
too (`checks.apk`), so every PR proves it still builds.

### The netsam.com pilots

| Output | App | Package | Starts at |
|---|---|---|---|
| `apk-netsam` | Netsam (white icon) | `com.netsam.bfsapps` | `https://bfsapps.netsam.com/bfslogin` |
| `apk-netsam-dev` | BFS Dev (dark icon) | `com.netsam.bfsdev` | `https://bfsdev.netsam.com/bfslogin` |

```sh
nix build .#apk-netsam
ls result/
# netsam-bfsapps.apk  netsam-bfsapps.apk.sha256
```

They are two apps, so a phone can have both. Only the basics are locked
down:

- No address or search bar. The app starts on the site, and the back
  button leads back to it.
- Links work, also to other https sites (`openLinks`). A Google Maps link
  opens the Google Maps app when the kiosk shows that app, else the map
  opens in this one.
- Pages load scripts, fonts, data and frames from any https host
  (`anyResources`): the login page's badge scanner comes from `unpkg.com`.
- The camera works on `netsam.com` and its subdomains only.
- Uploads work. A field for photos only opens the camera
  (`newPhotosOnly`).
- Downloads are off: only drivers use the apps, and they need none.
  Printing is not built.

!!! warning "Signed with the public demo key"
    Fine for a pilot. Before real use, give each its own key; phones must
    uninstall the pilot first, because Android refuses an update with
    another signature.

No Gradle and no Android Studio. `android/build-apk.nix` runs the Android
SDK tools from nixpkgs' `androidenv` in one derivation:

```mermaid
flowchart LR
  res["res/ + config.xml"] --> aapt2c["aapt2 compile"] --> aapt2l["aapt2 link"]
  manifest["AndroidManifest.xml"] --> aapt2l
  aapt2l --> rjava["R.java"]
  java["MainActivity.java"] --> javac
  rjava --> javac --> d8 --> dex["classes.dex"]
  aapt2l --> apk["base.apk"]
  dex --> apk --> zipalign --> apksigner --> out["android-apk-demo.apk"]
```

The Android SDK is unfree and needs Google's SDK license accepted.
`flake-parts/apk.nix` does that for `androidenv` alone, in its own copy
of the org nixpkgs; nothing else in the flake allows unfree packages.

### The Wi-Fi app

`apk-wifi` (`systems.external.wifi`) lets the user of a kiosk join a Wi-Fi
network without Android's Settings. It lists the networks in range, asks
for the password and shows whether the phone is online. **Other network**
takes a typed name, for a network that hides its own.

- The phone remembers each network and changes between them by itself, in
  this app or not.
- It opens no other app or screen, so it leads nowhere else.
- Show it in the kiosk next to the main app, and grant it **Location**
  (Permissions, under the app in MDMesh): Android tells only apps with that
  permission which networks are in range. Location must also be on:
  **Location services** in the configuration.
- Not supported: networks with a sign-in page (hotels), and company
  networks with a user name.
- A network saved outside the app, such as the one from enrollment, can be
  joined here, but its password cannot be changed here.
- It targets Android 9 (SDK 28): Android lets newer apps only suggest a
  network. A future Android may refuse to install it.
- Tried on a real phone: joining and changing between networks works.

## Test the apps

```sh
apk-test        # everything; or: apk-test web, wifi or setup
```

It starts an Android 16 emulator, locks it to one app as MDMesh's kiosk
does, and checks:

| Test | Checks |
|---|---|
| `photo` | a photo field opens the camera and the photo reaches the page |
| `file` | a field for other files opens the file picker |
| `links` | an https link opens in the app and Back returns; plain http is blocked |
| `maps` | a map link opens in the app, or in Google Maps when the kiosk shows it |
| `wifi` | a wrong password is refused, the right one joins, Wi-Fi off and on |
| `setup` | `phone-setup` changes a new phone, then nothing on the second run |

The web tests use a build with the Netsam options on this docs site, so
they never touch the live one. It needs KVM and the internet, takes a few
minutes, and is not part of `check`. The first run downloads the
emulator. Failures leave a screenshot and a log in `.apk-tests/`.

## Upload the apps with one command

In the devenv shell, with everything committed:

```sh
mdmesh-upload                    # asks which app; Enter takes Netsam
mdmesh-upload netsam-dev         # BFS Dev, without asking (also: netsam, wifi, all)
mdmesh-upload --assign 4 netsam  # and install it through configuration 4
```

- It builds the APKs, signs in to MDMesh (1Password asks once), uploads
  what is new, then downloads each APK again and compares the SHA-256.
- Without `--assign` no phone changes. With it, every phone on that
  configuration gets the new version. The number is in the address of the
  configuration's page in the console.
- Running it twice is safe: a version that is there already is skipped.
- It uploads the commit you are on. For the latest: `git switch main &&
  git pull` first.

## See and change the live server

```sh
mdmesh-status                            # Test v1: check-ins, installs, kiosk apps
mdmesh-api background wallpaper.png 4    # the kiosk's background
mdmesh-api grant <package> 4 CAMERA      # a permission, so nobody is asked
mdmesh-api unassign <package> 4          # out of the kiosk; --uninstall: off the phones
```

1Password asks once per command. `mdmesh-api` runs the script of the
mdmesh skill from the clone in `~/external-systems/skills`, reads every
change back and fails when the server did not keep it.

## Set up a phone's Android settings

MDMesh cannot change most of Android's settings. `phone-setup` does, over
USB or Wi-Fi, on every connected phone at once:

```sh
phone-setup --check    # what differs; changes nothing
phone-setup            # set it
phone-setup --done     # set it, then turn USB and Wireless debugging off
```

It sets the wallpaper (home and lock screen), full brightness, a 30 minute
screen timeout, no rotation, 3-button navigation, 60 Hz, all volumes at
their maximum, a 12-hour clock, no notifications on the lock screen, no
notification dots or light, no app with notification access, the power menu on the Power button, and turns off
the Emergency SOS gesture, the assistant on Home and "prevent ringing". On
a Ulefone also the network speed and the charging animation `Explore`.

- Safe to repeat: it writes only what differs, reads everything back, and
  fails when a value did not stay.
- It leaves a phone alone that MDMesh does not manage (`--any` overrides).
- The wallpaper is `android/setup/wallpaper.png`, or `--wallpaper FILE`. A
  small app sets it, centered, and is removed again. The first run sets it even when
  it is the same picture: Android does not say which one it has.
- Everything stays after a restart but one thing: two Ulefone apps
  (`com.pri.recordai`, `com.pri.dynamicwindow`) give themselves
  notification access again each time the phone starts. Disabling them
  does not help: the phone enables them again at the next start.
- By hand on each phone: crisis, earthquake and unknown tracker alerts,
  and emergency location.

Per phone, after enrollment:

1. Leave the kiosk. **Settings → About phone**: tap **Build number** 7
   times. **Developer options**: turn on **USB debugging**.
2. Plug it in with a cable that carries data, and tap **Allow**.
3. Run `phone-setup`, and set the settings above by hand.
4. Run `phone-setup --done`.

!!! warning "Never give a driver a phone with debugging on"
    USB debugging works in the kiosk too, and goes around it: a computer
    the phone allows can install apps and change settings. `--done` turns
    it off, but only when everything before it went well.

Over Wi-Fi, with the phone and the computer on the same network, turn on
**Wireless debugging** instead and open its screen:

```sh
phone-setup pair ADDRESS:PORT      # "Pair device with pairing code" shows both
phone-setup connect ADDRESS:PORT   # the port of the main screen: another one
phone-setup
```

A phone that already allowed this computer over USB needs no `pair`. It
also works over Tailscale.

Tried in December 2026 on two RugKing 4 Pro (Android 16):

| Phone | First run | Second run | After a restart |
|---|---|---|---|
| Set by hand before, USB | 1 changed (wallpaper) | 0 changed | notification access came back |
| Same phone, Wi-Fi, 3 settings altered | 3 changed, 11 s | 0 changed, 1 s | not tried |
| New, just enrolled, USB | 22 changed, 38 s | 0 changed | notification access came back |

Not tried: `pair` with a code, several phones at once, a phone with a PIN.

## Put it on a phone with MDMesh

1. **Apps → Custom APK**, then either:
    - **Use a link** (no build needed): the MDMesh server's own nginx
      serves the APK CI built, at
      `https://<mdmesh>/apks/android-apk-demo.apk`. Paste the SHA-256
      from `https://<mdmesh>/apks/android-apk-demo.apk.sha256` (the first
      64 characters) and the package name below.
    - **Upload a file**: drop `result/android-apk-demo.apk`.
2. Check the details: package `systems.external.androidapk`.
3. **Add to library**.
4. In the configuration, set the app to **Install** and tick **Show in
   kiosk**. For a phone that only runs this app, make it the **Main
   app** and leave it as the only app shown in kiosk.
5. The camera: in kiosk mode MDMesh's agent allows it by itself;
   outside kiosk Android asks once. Only an uploaded APK also gets a
   **Permissions** section under the app (MDMesh reads the permissions
   from the file), where **Camera** can be set to **Grant**. See
   [Camera](camera.md#1-live-camera-getusermedia).
6. **Save and apply**.

Each commit gets a higher `versionCode` (the commit time), so a new
build installs over the old one as an update. On the link route, a new
commit reaches the MDMesh server with `nix flake update android-apk` in
home and a deploy; add it in the console as a new version with the new
checksum.

## Signing: the public demo key

Android installs only signed APKs, and an update must carry the same
signature as the first install.

!!! danger "The demo key is public"
    `android/signing/demo-only.p12` (password `android-apk-demo`, alias
    `demo`) is committed on purpose, so every build signs the same way.
    Anyone can sign an "update" with it. Use it for demos only.

| | |
|---|---|
| Certificate | `CN=external-systems android-apk PUBLIC DEMO KEY - DO NOT TRUST` |
| SHA-256 | `3166b539432f7b58651134333d31bd40ba7f0895fea57d47979cd6269081b960` |

A real app gets its own key, kept in 1Password and loaded through
varlock at signing time, never committed.

## Wrap another site

`android/package.nix` is a plain function. Call it with another site:

```nix
pkgs.callPackage (self + /android/package.nix) {
  inherit (androidPkgs) androidenv;
  pname = "driver-app";
  appId = "com.example.driver";       # one per app, never reused
  appName = "Driver";
  icon = ./driver.xml;                # Android vector drawable; the demo's if unset
  startUrl = "https://driver.example.com/";
  allowedHosts = ["login.example.com"]; # extra hosts the app may load
  allowedDomains = ["example.org"];     # a domain and all its subdomains
  imageHosts = ["img.shields.io"];      # images only, from these hosts
  anyResources = false;                 # true: pages may load content from any https host
  newPhotosOnly = false;                # true: image inputs take a new photo, never an old one
  openLinks = false;                    # true: links may lead to any https site
  versionCode = lib.max 1 self.lastModified;
  versionName = "1.0";
  keystore = ...;                     # the app's own key, not the demo key
  keystorePassword = ...;
  keyAlias = ...;
}
```

The start URL's host is always allowed. Every page, script, image and
font must come from an allowed host: list each CDN or sign-in site the
web app needs in `allowedHosts`, or set `anyResources = true` to lock
only the pages.
