# android-apk

[![ci](https://img.shields.io/github/actions/workflow/status/external-systems/android-apk/ci.yml?branch=main&label=ci&logo=github)](https://github.com/external-systems/android-apk/actions/workflows/ci.yml)
[![release](https://img.shields.io/github/v/release/external-systems/android-apk?label=release&color=d97757)](https://github.com/external-systems/android-apk/releases/latest)
[![docs](https://img.shields.io/website?url=https%3A%2F%2Fandroid-apk.external.systems%2F&label=docs&up_message=online&down_message=offline)](https://android-apk.external.systems/)
[![built with Nix](https://img.shields.io/badge/built_with-Nix-5277C3?logo=nixos&logoColor=white)](https://nixos.org)

A web site in a locked-down Android app, built by Nix. This site is the
demo: the APK opens `https://android-apk.external.systems` full screen,
with JavaScript and the camera on, and nothing else reachable.

<p><strong data-where>Checking where this page runs…</strong></p>

## Try it

- [Camera](camera.md): a button that starts the phone's camera from the
  page, takes a photo, and a photo input.
- [Lockdown](lockdown.md): links, a web search, new windows and
  requests to other sites. In the app, each one is blocked.
- [Build and deploy](build.md): `nix build .#apk`, then upload it to
  MDMesh.
- [Tailscale](tailscale.md): phones on the tailnet, what a dev laptop
  can do with them, and wrapping a private site.

## What the app does

- **One site.** Only https pages on the allowed host load. Every other
  page, and every script, image or request to another host, is refused.
- **No way out.** No address bar, no tabs, no new windows, no downloads,
  no "Web search" or "Share" on selected text.
- **A real web app.** JavaScript and local storage are on. The camera is
  granted to the allowed host only.
- **Small and plain.** One Java activity around Android's WebView, about
  20 KB. No Gradle, no Android Studio.

<iframe src="slides/index.html" title="Slide deck"
  style="width: 100%; aspect-ratio: 16 / 9; border: 0;"
  allowfullscreen></iframe>
