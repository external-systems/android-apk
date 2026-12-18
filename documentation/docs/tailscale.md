# Tailscale

The managed phones can join the org's tailnet (Headscale, the
self-hosted Tailscale server). That gives a developer's laptop a
private path to each phone, and the web app a way to reach a site that
is not on the public internet.

!!! note "Not tested on our phones yet"
    The tailnet side (the `tag:phone` policy) is deployed. The phone
    steps below follow the Tailscale and Headscale docs; this page gets
    updated once they are tried on the demo phones.

## Who reaches whom

Phones join with a key tagged `tag:phone`. In the policy that tag
reaches nothing; people's laptops reach the phones.

```mermaid
flowchart LR
  laptop["Dev laptop<br/>(tailnet user)"] -->|any port| phone["Phone<br/>tag:phone"]
  phone -. blocked .-> laptop
  phone -. blocked .-> servers["Servers, PCs, cache"]
  phone -->|as before| internet["Internet<br/>(MDMesh, this site)"]
```

| From | To | Allowed |
|---|---|---|
| A laptop or PC of the tailnet | a phone, any port | yes |
| A phone | any tailnet node | no |
| A phone | the internet | yes, as without Tailscale (no exit node) |

A lost phone can't be used to get into the network: it reaches nothing.
Cut it off completely with `headscale nodes expire` (or `delete`) on
the server, and wipe it from MDMesh.

## Join a phone

Do this before turning on kiosk mode: the kiosk hides the Tailscale app.

1. Install Tailscale on the phone.
2. Tailscale app → **⋮** → **Use custom coordination server** →
   `https://hs.<org>`.
3. **Use an auth key**: paste the key from 1Password
   (`Personal/headscale-phone-authkey`), then tap **Connect**, not
   **Log in**.
4. Android settings → **Network → VPN → Tailscale** → turn on
   **Always-on VPN**, so it reconnects after a restart.
5. Android settings → **Apps → Tailscale → Battery** → **Unrestricted**,
   so Android doesn't stop it.

The phone shows up as `<device-name>.tail.<org>`. Give it a clear name
on the server: `headscale nodes rename -i <id> driver-phone-01`.

MDMesh can't do these steps for you yet. Steps 2 and 3 could become the
Tailscale app's managed configuration (`LoginURL`, `AuthKey`) once
MDMesh can send app settings (upstream PR #221).

## What a dev laptop can do

### See the phone

```sh
tailscale status                 # is the phone online, and since when
tailscale ping driver-phone-01   # direct or relayed, and how fast
```

### ADB over the tailnet

ADB is Android's debug bridge: logs, installs, screenshots, a shell.
It is normally USB-only.

1. Once, at a desk, with the phone on USB: turn on **Developer options →
   USB debugging**, then:
   ```sh
   adb tcpip 5555
   ```
2. From then on, from anywhere on the tailnet:
   ```sh
   adb connect driver-phone-01.tail.<org>:5555
   ```
   The first time, the phone asks to allow your laptop's key: tap
   **Allow**.

What it gives you:

| Task | Command |
|---|---|
| Live logs of the web app | `adb logcat \| grep -i chromium` |
| A screenshot | `adb exec-out screencap -p > phone.png` |
| See and use the screen | `scrcpy --tcpip=driver-phone-01.tail.<org>:5555` |
| Install a test build | `adb install -r result/android-apk-demo.apk` |
| A shell | `adb shell` |

`adb tcpip` lasts until the phone restarts. Use it on test phones: ADB
is full control of a phone. Leave developer options off on phones in
the field.

### Debug the web page

The wrapper turns WebView debugging off, as a release app should. A
debug build that turns it on (`WebView.setWebContentsDebuggingEnabled`)
would let Chrome on the laptop inspect the page over ADB
(`chrome://inspect`): console, network, the DOM. Not built yet.

### Remote support apps

A support app on the phone (RustDesk, for example) is reachable straight
over the tailnet: no relay server, and nothing exposed on the internet.

## A private site

The wrapper can open a site that only tailnet members can reach, such
as a driver app that should never be public.

```mermaid
flowchart LR
  phone["Phone (tag:phone)"] -->|tailnet, https| site["driver.&lt;org&gt;<br/>nginx on a server,<br/>tailnet only"]
  internet["Anyone else"] -. no route .-> site
```

What it takes:

1. **Serve the site on the tailnet only**: nginx on a server, listening
   on its tailnet address, not on the internet.
2. **Let phones reach it**: one line in home's `inventory.nix`, for
   example `"tag:phone".reach = ["tag:cache:443"];` (euc-hel-0 is tagged
   `tag:cache`).
3. **A real certificate**: the wrapper refuses plain http and untrusted
   certificates. Headscale can't issue certificates for tailnet names,
   so use a normal DNS name with Let's Encrypt's DNS-01 challenge (no
   open port needed), and point the name at the server's tailnet
   address with a MagicDNS extra record.
4. **Wrap it**: build an APK with `startUrl = "https://driver.<org>/"`
   (see [Build and deploy](build.md)).

A phone off the tailnet can't open the site at all: the app shows an
error page instead.

## Who uses what

| Who | Needs | Through |
|---|---|---|
| Driver | The app, the camera, a private site | MDMesh installs the app; the tailnet carries the private site |
| Developer | Logs, screenshots, the live screen, test builds | ADB and scrcpy over the tailnet |
| Support | See what the driver sees | scrcpy, or a support app, over the tailnet |
| IT admin | Install and update apps, kiosk, permissions | MDMesh (no tailnet needed) |
| Anyone, for a lost phone | Lock it out | Wipe in MDMesh; `headscale nodes expire` |
