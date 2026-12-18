// The camera and lockdown demos. Loaded on every page (docs.nix
// extra_javascript); each part runs only on the page that has its elements.
(() => {
  const $ = (id) => document.getElementById(id);
  const inApp = navigator.userAgent.includes("ExternalSystemsWebApk/");

  document.querySelectorAll("[data-where]").forEach((el) => {
    el.textContent = inApp
      ? "You are inside the wrapper app."
      : "You are in a normal browser, not the wrapper app.";
  });

  // Camera: getUserMedia() live preview, a snapshot, and a photo input.
  const video = $("cam-video");
  if (video) {
    const status = $("cam-status");
    const say = (text) => {
      status.textContent = text;
    };
    let stream = null;

    $("cam-start").addEventListener("click", async () => {
      if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
        say("No camera API here (getUserMedia). It needs an https page.");
        return;
      }
      try {
        stream = await navigator.mediaDevices.getUserMedia({
          video: {facingMode: {ideal: "environment"}},
          audio: false,
        });
        video.srcObject = stream;
        await video.play();
        const track = stream.getVideoTracks()[0];
        say(`Camera on: ${track.label || "camera"}.`);
      } catch (err) {
        say(`Camera refused: ${err.name}. ${err.message}`);
      }
    });

    $("cam-snap").addEventListener("click", () => {
      if (!stream) {
        say("Start the camera first.");
        return;
      }
      const canvas = document.createElement("canvas");
      canvas.width = video.videoWidth;
      canvas.height = video.videoHeight;
      canvas.getContext("2d").drawImage(video, 0, 0);
      $("cam-photo").src = canvas.toDataURL("image/jpeg", 0.85);
      say(`Photo taken: ${canvas.width} × ${canvas.height}.`);
    });

    $("cam-stop").addEventListener("click", () => {
      if (stream) {
        stream.getTracks().forEach((t) => t.stop());
      }
      stream = null;
      video.srcObject = null;
      say("Camera off.");
    });

    $("cam-file").addEventListener("change", (event) => {
      const file = event.target.files[0];
      if (file) {
        $("cam-file-photo").src = URL.createObjectURL(file);
        say(`Photo picked: ${file.name || "photo"}, ${Math.round(file.size / 1024)} KB.`);
      }
    });
  }

  // Lockdown: requests to other sites should fail inside the app.
  const table = $("lock-results");
  if (table) {
    const row = (name, expect, run) => ({name, expect, run});
    const image = (url) =>
      new Promise((resolve) => {
        const img = new Image();
        img.onload = () => resolve(true);
        img.onerror = () => resolve(false);
        img.src = `${url}${url.includes("?") ? "&" : "?"}t=${Date.now()}`;
      });
    const tests = [
      row("This site, fetch()", "works", () =>
        fetch("index.html", {cache: "no-store"}).then((r) => r.ok)),
      row("api.github.com, fetch()", "blocked", () =>
        fetch("https://api.github.com/zen", {cache: "no-store"}).then((r) => r.ok)),
      row("github.githubassets.com, image", "blocked", () =>
        image("https://github.githubassets.com/favicons/favicon.png")),
      // The one exception: images (only) from the image host.
      row("img.shields.io, image (badge)", "works", () =>
        image("https://img.shields.io/badge/locked-down-d97757")),
      row("img.shields.io, fetch()", "blocked", () =>
        fetch("https://img.shields.io/badge/locked-down-d97757", {cache: "no-store"}).then((r) => r.ok)),
    ];

    $("lock-run").addEventListener("click", async () => {
      table.innerHTML = "";
      for (const t of tests) {
        const tr = document.createElement("tr");
        const ok = await t.run().catch(() => false);
        const got = ok ? "works" : "blocked";
        const verdict = inApp ? (got === t.expect ? "✅" : "❌") : "–";
        for (const text of [t.name, t.expect, got, verdict]) {
          const td = document.createElement("td");
          td.textContent = text;
          tr.appendChild(td);
        }
        table.appendChild(tr);
      }
    });

    $("lock-window").addEventListener("click", () => {
      window.open("https://www.wikipedia.org/", "_blank");
    });
  }
})();
