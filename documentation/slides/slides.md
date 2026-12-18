# A web app, locked in an APK

One site, full screen, nothing else reachable. Built by Nix.

Note: Press `S` for the speaker view, `F` for fullscreen.

---

## The goal

- A phone in an MDMesh kiosk runs **one web app**
- JavaScript on, the **camera** works from a button in the page
- No address bar, no search, no other sites

---

## How

- One Java activity around Android's **WebView**
- `nix build .#apk`: aapt2, javac, d8, zipalign, apksigner
- No Gradle, no Android Studio: about **20 KB**

--

## The checks

- Every page: allowed host and https, or blocked
- Every request: scripts, images, `fetch()` to other hosts refused
- Camera: granted to the allowed host only
- Selected text: no Web search, Share or Translate

---

## Deploy

1. `nix build .#apk`
2. MDMesh: Apps → Custom APK → upload
3. Configuration: Install, Show in kiosk, Camera: Grant

---

## Next

- A driver app: its own site, its own key from 1Password
- `allowedHosts` for its sign-in and CDN hosts

---

# Thanks
