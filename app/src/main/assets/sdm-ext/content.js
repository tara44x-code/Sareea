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

// ---------------------------------------------------------------- reader view (top page only)
// The app sends {kind:"reader"} over this page's own port; the page turns into a clean article and back.
(function () {
  "use strict";
  if (window !== window.top) return;
  let saved = null;

  function bestBlock() {
    const direct = document.querySelector("article, [role=main] article, main article");
    if (direct && direct.innerText.length > 600) return direct;
    let best = null, score = 0;
    document.querySelectorAll("article, main, [role=main], section, div").forEach((el) => {
      let s = 0;
      el.querySelectorAll(":scope > p, :scope > div > p").forEach((p) => { s += p.innerText.length; });
      if (s > score) { score = s; best = el; }
    });
    return best || document.body;
  }

  function cleanCopy(src) {
    const out = document.createElement("div");
    const keep = /^(P|H2|H3|H4|IMG|FIGURE|BLOCKQUOTE|UL|OL|PRE|TABLE)$/;
    src.querySelectorAll("p, h2, h3, h4, img, figure, blockquote, ul, ol, pre, table").forEach((el) => {
      if (!keep.test(el.tagName)) return;
      // skip things nested in something already taken
      if (el.parentElement && el.parentElement.closest("figure, blockquote, ul, ol, pre, table") &&
          !/^(FIGURE|BLOCKQUOTE|UL|OL|PRE|TABLE)$/.test(el.tagName)) return;
      if (el.tagName === "P" && el.innerText.trim().length < 2) return;
      const c = el.cloneNode(true);
      c.querySelectorAll("script, style, iframe, button, form, nav, aside").forEach((x) => x.remove());
      c.removeAttribute("style"); c.removeAttribute("class");
      out.appendChild(c);
    });
    return out;
  }

  function toggleReader() {
    if (saved) {
      document.documentElement.innerHTML = saved.html;
      window.scrollTo(0, saved.y);
      saved = null;
      return;
    }
    const og = document.querySelector('meta[property="og:title"]');
    const title = (og && og.content) || document.title || "";
    const body = cleanCopy(bestBlock());
    saved = { html: document.documentElement.innerHTML, y: window.scrollY };
    document.documentElement.innerHTML =
      '<head><meta name="viewport" content="width=device-width,initial-scale=1"><style>' +
      "body{background:#14101f;color:#e9e6f2;font:19px/1.75 system-ui,sans-serif;margin:0;padding:24px 18px 80px}" +
      ".r{max-width:720px;margin:auto}h1{font-size:1.6em;line-height:1.3;color:#fff}" +
      "img,figure{max-width:100%;height:auto;border-radius:10px}a{color:#7ee0ff}" +
      "blockquote{border-inline-start:4px solid #9b5cff;margin:0;padding:4px 14px;color:#cfc7e6}" +
      "pre{white-space:pre-wrap;background:#0c0a14;padding:12px;border-radius:8px}" +
      ".src{color:#9b93b8;font-size:.8em;margin-bottom:18px}" +
      "</style></head><body><div class=r dir=auto></div></body>";
    const box = document.querySelector(".r");
    const h = document.createElement("h1"); h.textContent = title; box.appendChild(h);
    const s = document.createElement("div"); s.className = "src"; s.textContent = location.hostname; box.appendChild(s);
    box.appendChild(body);
    window.scrollTo(0, 0);
  }

  try {
    const port = browser.runtime.connectNative("sdm-page");
    port.onMessage.addListener((m) => {
      if (m && m.kind === "reader") toggleReader();
    });
  } catch (e) {}
})();
