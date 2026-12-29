# Lockdown

<p><strong data-where>Checking where this page runs…</strong></p>

Inside the app, only `https://android-apk.external.systems` loads. Try
to leave it: every link and button below should fail with a short
"Blocked" message at the bottom of the screen. In a normal browser they
all work.

## Links to other sites

- <a href="https://www.google.com/">Google</a>
- <a href="https://github.com/external-systems/android-apk" target="_blank" rel="noopener">This repo on GitHub (new tab)</a>
- <a href="http://android-apk.external.systems/">This site over plain http</a>

<p>
  <button id="lock-window" class="md-button" type="button">Open Wikipedia in a new window</button>
</p>

## Search the web

<form action="https://duckduckgo.com/" method="get" markdown="0">
  <input name="q" type="search" placeholder="Search DuckDuckGo" aria-label="Search DuckDuckGo">
  <button class="md-button" type="submit">Search</button>
</form>

The search box at the top of this site still works: it only searches
this site, offline, in the page.

## Requests from the page

Pages also load scripts, images and data from other sites. The app
refuses those too, with one exception: **images** from `img.shields.io`,
so the badges on the home page show. Only images: a `fetch()` to it, a
frame of it, or a tap on a badge (a link to GitHub) is still blocked.

<p>
  <button id="lock-run" class="md-button md-button--primary" type="button">Run the checks</button>
</p>

<table>
  <thead><tr><th>Request</th><th>Expected in the app</th><th>Result</th><th>Pass</th></tr></thead>
  <tbody id="lock-results"></tbody>
</table>

## What the app turns off

| Turned off | How |
|---|---|
| Other sites | Pages and requests outside the allowed host are refused (`shouldOverrideUrlLoading`, `shouldInterceptRequest`); only images from the image hosts (`img.shields.io`) get through. Another app can allow whole domains, or any https content inside its pages ([Wrap another site](build.md#wrap-another-site)); this one allows neither |
| Plain http | Only https loads; cleartext traffic is off |
| Address bar, tabs | There are none: a single WebView fills the screen |
| New windows | `window.open` and `target="_blank"` load in the same view, through the same check |
| Web search, Share, Translate | Removed from the selected-text menu; only Cut, Copy, Paste and Select all stay |
| Downloads | Refused |
| Files on the phone | No file or content access from the page. A file input gets only the photo taken or the file picked for it |
| Location | Refused |
| Microphone | Refused; only the camera is granted, and only to the allowed host |

The back button goes back a page. On the first page it closes the app,
or does nothing in a single-app kiosk.
