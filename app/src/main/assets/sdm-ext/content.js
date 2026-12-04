// Reads the players on the page (also inside embedded frames):
// file, real width/height, length, and subtitle tracks.
(function () {
  "use strict";
  let last = "";
  function scan() {
    const videos = [];
    document.querySelectorAll("video").forEach((v) => {
      videos.push({
        src: v.currentSrc || v.src || "",
        w: v.videoWidth || 0,
        h: v.videoHeight || 0,
        d: isFinite(v.duration) ? v.duration : 0,
        playing: !v.paused && !v.ended,
        t: v.currentTime || 0,
      });
    });
    const tracks = [];
    document.querySelectorAll("track[src]").forEach((t) => {
      tracks.push({ src: t.src, label: t.label || t.srclang || "" });
    });
    if (!videos.length && !tracks.length) return;
    const og = document.querySelector('meta[property="og:title"],meta[name="twitter:title"]');
    const hd = document.querySelector("h1") || document.querySelector("h2");
    const titles = window === window.top
      ? [og ? og.content : "", hd ? hd.innerText : "", document.title].map((t) => (t || "").trim().slice(0, 200))
      : [];
    const msg = { kind: "dom", page: location.href, top: window === window.top, videos, tracks, titles };
    const key = JSON.stringify(msg);
    if (key === last) return;
    last = key;
    browser.runtime.sendMessage(msg).catch(() => {});
  }
  document.addEventListener("loadedmetadata", scan, true);
  document.addEventListener("play", scan, true);
  document.addEventListener("playing", scan, true);
  // Next episode in the same page: the player changes its file.
  document.addEventListener("emptied", () => setTimeout(scan, 800), true);
  setTimeout(scan, 1500);
  setTimeout(scan, 5000);
})();
