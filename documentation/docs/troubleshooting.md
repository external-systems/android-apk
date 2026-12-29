# Troubleshooting

Problems seen on the managed phones, and what fixed them.

## Swipe up does nothing in kiosk mode

**What you see:** in the MDMesh kiosk, swiping up no longer goes home or
shows the open apps. The back gesture is the only way out of an app.

**Fix:** use the 3-button navigation bar.

1. MDMesh → the phone's configuration → turn **Kiosk mode** off, save, and
   wait until the phone has left the kiosk.
2. On the phone, open Android settings and search for **navigation**. The
   menu's name differs per phone: **System navigation**, **Navigation
   mode** or **Navigation bar**.
3. Pick **3-button navigation**.
4. MDMesh → turn **Kiosk mode** on again and save.

The Home and Recents buttons now work in the kiosk.

**Check first:** the configuration must allow both buttons. In its kiosk
settings, **Home button** and **Recents button** are on **Allow**. Recents
needs Home.

**Why:** probably because on many phones the maker's own home screen app
handles the swipes, and the kiosk replaces that app. We saw it with both
buttons allowed in MDMesh, and 3-button navigation fixed it.

!!! tip "New phones"
    Set 3-button navigation before you turn on kiosk mode.

## A "take photo" button opens an empty picker

**What you see:** a web page's photo button shows a photo or file picker,
with no camera. A scanner in the page, with a live picture, does work.

**Fix:** update the app to a build from 29 December 2026 or later. Older
builds always opened the picker. Which button opens what:
[Camera](camera.md#2-photo-input).

## A map opens inside the app, not in Google Maps

**What you see:** in a netsam app, a Google Maps link shows the map as a
web page. The back button returns to the site.

**To use the Google Maps app instead:** MDMesh → the phone's configuration
→ **Google Maps** (`com.google.android.apps.maps`) → **Install** and
**show in kiosk**. The kiosk then also has a Google Maps icon.

**Why:** Maps always opens as an app of its own, and a kiosk opens only
the apps it shows. The phone's camera is different: it opens inside the
app that asks for it.

## Remove "MDMesh Kiosk" from the top of the kiosk

**What you see:** the kiosk's app grid has the title **MDMesh Kiosk**.

**Fix:** needs the MDMesh release after 0.7.0-rc.1, on the server *and* in
the phone's agent. Then: the configuration → kiosk settings → **Kiosk
title** → **Hidden** (or **Custom** for your own text).

**Until then:** the title is fixed text in the agent, with no setting. Only
the grid has it: with one app as the **Main app**, and no other shown in
kiosk, the phone opens that app full screen without a title.
