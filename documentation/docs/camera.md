# Camera

<p><strong data-where>Checking where this page runs…</strong></p>

Two ways a web page can use the phone's camera. Both work inside the
wrapper app. A driver app needs one of them for photos of loads,
documents or damage.

## 1. Live camera (getUserMedia)

The page asks for the camera and shows a live preview. This works in a
kiosk too: no other app opens.

<div class="cam-demo" markdown="0">
  <p>
    <button id="cam-start" class="md-button md-button--primary" type="button">Start camera</button>
    <button id="cam-snap" class="md-button" type="button">Take photo</button>
    <button id="cam-stop" class="md-button" type="button">Stop</button>
  </p>
  <p id="cam-status" role="status">Camera off.</p>
  <video id="cam-video" playsinline muted style="width: 100%; max-width: 480px; background: #141413; border-radius: 6px;"></video>
  <p><img id="cam-photo" alt="" style="width: 100%; max-width: 480px; border-radius: 6px;"></p>
</div>

Who allows the camera:

- **In MDMesh kiosk mode** (agent 0.6.0 or later): MDMesh's agent
  answers the app's permission request itself, so the camera starts
  without a prompt.
- **Outside kiosk**: Android asks once, **Allow** or **Don't allow**.
- **Grant it ahead of time**: MDMesh 0.6 can set **Grant** per app, but
  only for an app added with **Upload a file**. MDMesh reads the
  permissions out of the uploaded APK, and then shows **Permissions · N
  available** under the app in the configuration (set to **Install**).
  An app added with **Use a link** gets no such section, so the console
  offers only the install choice (Install, Hide, Remove).

## 2. Photo input

A plain HTML file input with `capture`. The app opens the phone's own
camera app and hands the photo to the page.

<div class="cam-demo" markdown="0">
  <p><input id="cam-file" type="file" accept="image/*" capture="environment"></p>
  <p><img id="cam-file-photo" alt="" style="width: 100%; max-width: 480px; border-radius: 6px;"></p>
</div>

| The page's input | What opens |
|---|---|
| `accept="image/*" capture` | The camera |
| `accept="image/*"`, `.jpg`, or no `accept` | A choice: **Take photo** or **Choose a file** |
| Another type, such as `accept="application/pdf"` | The file picker |

- **New photos only**: an app built with `newPhotosOnly = true`, as the
  netsam pilots are, never opens a picker. An input that takes photos goes
  straight to the camera, with or without `capture`. Any other input, such
  as PDF only, is refused: "Only new photos can be added in this app".
- **In a kiosk** the camera opens on top of the app, and the kiosk stays
  locked. It was tested in lock task mode with the features MDMesh turns
  on, on an Android 14 emulator.
- **"The camera is not allowed on this device"**: the app has no camera
  permission, or the phone has no camera app. In MDMesh set **Camera** to
  **Grant**, and do not remove or hide the phone's camera app.
- **The photo** goes to the app's own cache, not the gallery. It is
  deleted when a later photo is taken, once it is a day old.

## How the app allows it

- The APK asks for one permission for this: `CAMERA`.
- When the page asks for the camera, the app checks that the page is on
  `https://android-apk.external.systems`. Any other site is refused.
- It grants the camera only. Microphone, location and other requests
  are refused.
