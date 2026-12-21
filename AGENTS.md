# AGENTS.md

A demo of a locked-down Android web app built by Nix: `packages.x86_64-linux.apk` is an APK whose one WebView opens https://android-apk.external.systems (this repo's own docs site) and refuses every other site, with JavaScript and the camera on. It is uploaded to MDMesh as a custom APK. Standalone: nothing consumes it.

## Layout
- `flake.nix`: consumer-facing inputs (all follow external-systems/pkgs); imports `org-pkgs.flakeModules.default` (treefmt, docs and slides, lock-sync). No dev partition, no `dev/flake.nix`.
- `flake-parts/`: consumer-facing flake-parts modules, auto-imported (import-tree).
- `android/`: the app. `package.nix` builds it without Gradle (androidenv's aapt2, javac, d8, zipalign, apksigner); `java/.../MainActivity.java` is the whole app; `AndroidManifest.xml`, `res/`; `signing/demo-only.p12` is the PUBLIC demo key.
- `flake-parts/apk.nix`: the demo APK (`packages.apk`, `packages.default`, `checks.apk`) and the androidenv nixpkgs that accepts the Android SDK license and allows only androidenv's unfree packages.
- `documentation/docs/camera.md`, `lockdown.md`, `javascripts/demo.js`: the pages the APK is tested against (camera button, blocked links and requests).
- `flake-parts/docs.nix`: `docs.*` settings that differ from the org defaults (pkgs' "Docs and slides" page).
- `devenv.yaml` + `devenv.lock` + `devenv.nix`: the dev shell. The org shell comes from external-systems/pkgs (`org-pkgs/devenv` in devenv.yaml).
- `vm-tests/`: NixOS VM tests, one `nixosLib.runTest` module per file (flakeModules.vmTests from org-pkgs). Built as `legacyPackages.<system>.vmTests.<name>`, never in `checks`.
- `documentation/`: MkDocs site (`docs/*.md`) and reveal.js deck (`slides/slides.md`). The MkDocs config and the deck's index.html are generated.
- `.github/workflows/ci.yml`: the org standard CI, calling the org-ci reusable workflow in external-systems/pkgs. On pushes to `main` only: the Pages deploy and the `<major>.<minor>.<commits>` release tag. Nothing runs on a pull request. Change CI only in pkgs, never here. `.github/rulesets/default.json`: the org branch ruleset (required status `local / flake-check`).
- `.vscode/`: nixd (Nix language server) settings, resolved from this flake's own inputs and `debug` options; nixd and alejandra come from the devenv shell.

## Tool loop
- The shell is devenv. If `DEVENV_ROOT` is unset, run commands with `devenv shell -- <cmd>`.
- `git add` new files before any `nix` command.
- `fmt`, then `check`. Both must pass before a change is done.
- `nix build .#apk` (x86_64-linux only; the remote builder may take it). Inspect it with the build tools' `aapt2 dump badging` and `apksigner verify --print-certs`.
- After `nix flake update org-pkgs`, run `sync-locks` in the same commit.
- VM tests: `vm-test --list`, `vm-test <name>` (local KVM) or `vm-test <name> --remote` (remote builder). Exit code is the result; logs in `.vm-tests/<name>/`.

## Rules
- The demo key in `android/signing/` is public on purpose (owner's decision): demos only. A real app's key lives in 1Password and comes in through varlock at signing time, never in git or the Nix store.
- The lockdown lives in `MainActivity.java`: keep the host check on navigation (`shouldOverrideUrlLoading`), on every request (`shouldInterceptRequest`; the only exception is `allowedImage`: images, never pages, from `imageHosts`) and on camera requests (`onPermissionRequest`). Add a permission to the manifest only with a matching check, and update `lockdown.md` with it.
- Java 8 source with no lambdas: javac compiles against `android.jar`, which has no `LambdaMetafactory`.
- `versionCode` is the commit time (`self.lastModified`), so each commit updates the installed app; never lower it.
- Load the `nix-style` skill before editing any `.nix` file.
- No dev-only inputs: tooling comes from org-pkgs. A test-only input that must not reach consumers is the rare case for a dev partition (ask first).
- Work on a branch and open a PR. Never push to `main`. Push with `push`, never bare `git push`: the check is local (the `pre-push` hook runs `check`; GitHub Actions checks nothing) and `push` posts the status `local / flake-check` a merge needs.
- VM tests run only by hand (`vm-test`), never in `checks`; they stay hermetic (no network, fake secrets built at build time).
- Never commit build output (`result*`, `_site/`, `site/`): docs and slides are built and deployed by CI on `main`.
