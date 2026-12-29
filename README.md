# android-apk

[![ci](https://img.shields.io/github/actions/workflow/status/external-systems/android-apk/ci.yml?branch=main&label=ci&logo=github)](https://github.com/external-systems/android-apk/actions/workflows/ci.yml)
[![release](https://img.shields.io/github/v/release/external-systems/android-apk?label=release&color=d97757)](https://github.com/external-systems/android-apk/releases/latest)
[![docs](https://img.shields.io/website?url=https%3A%2F%2Fandroid-apk.external.systems%2F&label=docs&up_message=online&down_message=offline)](https://android-apk.external.systems/)
[![built with Nix](https://img.shields.io/badge/built_with-Nix-5277C3?logo=nixos&logoColor=white)](https://nixos.org)

A locked-down Android WebView APK, built by Nix, around one public site: the demo wraps https://android-apk.external.systems (this repo's docs), with JavaScript and the camera on and every other site blocked.

## Build

```sh
nix build .#apk     # x86_64-linux; result/android-apk-demo.apk
nix build .#apk-netsam     # result/netsam-bfsapps.apk (pilot)
nix build .#apk-netsam-dev # result/netsam-bfsdev.apk (pilot, dev site)
nix build .#apk-wifi       # result/kiosk-wifi.apk (joins Wi-Fi networks from a kiosk)
mdmesh-upload              # asks which app, then puts it in the MDMesh library
```

Upload `result/android-apk-demo.apk` to MDMesh (Apps → Custom APK). The
docs site has the camera and lockdown demos and the MDMesh steps.

The APK is signed with a **public demo key** (`android/signing/`), so
builds update each other. Never use it for a real app.

## Develop

Needs Nix and devenv.

```sh
devenv allow     # auto-activates the shell on cd (after `devenv hook`)
fmt              # format and lint
check            # nix flake check
docs-build       # static docs to ./result-docs; open index.html from disk
devenv up        # live docs on :8981 and slides on :8982
```

Editor: VS Code with the Nix IDE extension uses `.vscode/settings.json`
(nixd hints from this flake's nixpkgs, flake-parts and NixOS options;
alejandra on format). Start it from the devenv shell, or install nixd
yourself, so `nixd` is on PATH.

## CI and branch protection

`.github/workflows/ci.yml` is the org standard: it calls the `org-ci`
reusable workflow in [external-systems/pkgs](https://github.com/external-systems/pkgs)
(see its CI docs page). Pushes to main deploy the docs to GitHub Pages and tag a
`<major>.<minor>.<commits>` release. Nothing runs on a pull request:
the check is local. The `pre-push` hook runs `check` (`nix flake
check`), and `push` (instead of `git push`) posts the commit status
`local / flake-check` that the ruleset requires for a merge.

One-time setup for a new repo:

```sh
# Settings > Pages > Source: GitHub Actions, then the branch ruleset:
gh api -X POST repos/external-systems/<repo>/rulesets \
  --input .github/rulesets/default.json
```

Private flake inputs (e.g. external-systems/secrets): give the repo access to
the `NIX_APP_CLIENT_ID` org variable and `NIX_APP_PRIVATE_KEY` org secret and set
`private-repos: secrets` under `with:` in `ci.yml`.
