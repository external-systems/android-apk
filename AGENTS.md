# AGENTS.md

A demo of a locked-down Android web app built by Nix: `packages.x86_64-linux.apk` is an APK whose one WebView opens https://android-apk.external.systems (this repo's own docs site) and refuses every other site, with JavaScript and the camera on. It is uploaded to MDMesh as a custom APK. A second output, `apk-netsam`, is a pilot that opens https://bfsapps.netsam.com/bfslogin and stays on netsam.com; `apk-netsam-dev` is the same for https://bfsdev.netsam.com/bfslogin. `apk-wifi` is a native app that joins Wi-Fi networks from a kiosk. Standalone: nothing consumes it.

## Where things are
- The app: `android/`. `java/.../MainActivity.java` is the app, `PhotoProvider.java` the place its photo inputs get their photo from; `package.nix` holds what is particular to a site and `build-apk.nix` the build every APK shares, without Gradle (androidenv's aapt2, javac, d8, zipalign, apksigner); `icons/` holds the launcher icons other than the demo's (`res/drawable/ic_launcher.xml`); `signing/demo-only.p12` is the PUBLIC demo key. `wifi/` is the Wi-Fi app: its own manifest, `WifiActivity.java`, icon and `package.nix`.
- The flake side: `flake-parts/apk.nix` (`packages.apk`, `packages.default`, `packages.apk-netsam`, `packages.apk-netsam-dev`, `packages.apk-wifi`, a check for each, and the androidenv nixpkgs that accepts the Android SDK license and allows only androidenv's unfree packages).
- The upload to MDMesh: `mdmesh-upload` (`devenv.nix`, `scripts/mdmesh-upload.{sh,py}`); its password reference is in `.env.schema`.
- The pages the APK is tested against: `documentation/docs/camera.md`, `lockdown.md`, `javascripts/demo.js` (camera button, blocked links and requests).
- `phone-setup`: `android/setup/` (`phone-setup.py` holds the settings and their values; the app only sets the wallpaper).
- The emulator tests: `android/test/` (`apk-test.py`; `kiosk/` is the device owner that locks the emulator).
- The standard files (`flake.nix`, `devenv.*`, `documentation/`, `.github/`, `.vscode/`) are the same in every org repo: `references/flake-standard.md` in the external-systems skill. CI changes are pkgs PRs, never made here.

## Tool loop
- The shell is devenv. If `DEVENV_ROOT` is unset, run commands with `devenv shell -- <cmd>`.
- `git add` new files before any `nix` command.
- `fmt`, then `check`. Both must pass before a change is done.
- `nix build .#apk`, `.#apk-netsam`, `.#apk-netsam-dev` or `.#apk-wifi` (x86_64-linux only; the remote builder may take it). Inspect it with the build tools' `aapt2 dump badging` and `apksigner verify --print-certs`.
- After `nix flake update org-pkgs`, run `sync-locks` in the same commit.
- `mdmesh-upload [netsam|netsam-dev|wifi|all]` puts the committed app (default: `netsam`) in the live MDMesh library (one 1Password approval) and changes no phone. `--assign <id>` changes every phone on that configuration: only on the owner's word.
- `phone-setup` writes to every connected phone MDMesh manages: only on the owner's word. `phone-setup --check` only reads.
- `apk-test [web|wifi|setup]` after a change to an app: the APKs in an emulator's locked kiosk (photo, file, links, maps; Wi-Fi passwords; `phone-setup` twice). By hand, needs KVM and the internet. Say in the PR what passed.
- `mdmesh-status [configuration]` reads the phones' check-ins and installs; `mdmesh-api <command>` changes the live server: only on the owner's word. Wait for a phone (10 minutes per check-in) in the background.
- VM tests: `vm-test --list`, `vm-test <name>` (local KVM) or `vm-test <name> --remote` (remote builder). Exit code is the result; logs in `.vm-tests/<name>/`.

## Who uses the pilots
Drivers, on company phones without a SIM: Wi-Fi in the truck and the warehouse is their only network. The website works whole inside the app, minus the browser's address bar; when unsure, choose the less strict option. Photos are always new ones. Downloads stay off (owner's decision: drivers need none).

## Rules
- The demo key in `android/signing/` is public on purpose (owner's decision): demos only, plus the `apk-netsam` and `apk-netsam-dev` pilots until each gets its own key. A real app's key lives in 1Password and comes in through varlock at signing time, never in git or the Nix store.
- The lockdown lives in `MainActivity.java`: keep the host check on navigation (`shouldOverrideUrlLoading`), on every request (`shouldInterceptRequest`; the only exceptions, never the main frame: `allowedImage`, images from `imageHosts`, and `allowedResource`, any https content inside a page when the app sets `anyResources`, as the netsam pilots do) and on camera requests (`onPermissionRequest`). An app that sets `openLinks`, as the netsam pilots do, lets links lead to any https site (`allowedLink`) and Google Maps links to the Maps app (`openMap`); the owner wants those pilots open rather than strict, the demo stays strict. Add a permission to the manifest only with a matching check, and update `lockdown.md` with it.
- The Wi-Fi app (`android/wifi`) opens no other app or screen and keeps passwords out of logs. Its build fails on another target SDK than 28 or an INTERNET permission.
- Java 8 source with no lambdas: javac compiles against `android.jar`, which has no `LambdaMetafactory`.
- `versionCode` is the commit time (`self.lastModified`), so each commit updates the installed app; never lower it.
- Load the `nix-style` skill before editing any `.nix` file.
- No dev-only inputs: tooling comes from org-pkgs. A test-only input that must not reach consumers is the rare case for a dev partition (ask first).
- Work on a branch and open a PR. Never push to `main`. Push with `push`, never bare `git push`: the check is local (the `pre-push` hook runs `check`; GitHub Actions checks nothing) and `push` posts the status `local / flake-check` a merge needs.
- VM tests run only by hand (`vm-test`), never in `checks`; they stay hermetic (no network, fake secrets built at build time).
- Never commit build output (`result*`, `_site/`, `site/`): docs and slides are built and deployed by CI on `main`.
