// SDM+ capture: watches every request in every frame (including embedded players)
// and tells the app about video, audio and subtitle files, with the referer and
// cookies the player used, so the download is accepted by the server.
"use strict";

// Connect lazily and reconnect if the app was not listening yet (or the port dropped).
let port = null;
function send(msg) {
  if (!port) {
    try {
      port = browser.runtime.connectNative("sdm");
      port.onDisconnect.addListener(() => { port = null; });
    } catch (e) {
      port = null;
      return;
    }
  }
  try { port.postMessage(msg); } catch (e) { port = null; }
}

const MEDIA_EXT = /\.(mp4|webm|mkv|mov|m4v|3gp|mp3|m4a|aac|ogg|opus|flac|m3u8|mpd)(\?|#|$)/i;
const SUB_EXT = /\.(srt|vtt|ass|ssa)(\?|#|$)/i;
const SEGMENT = /\.(ts|m4s|aac\d*|key)(\?|#|$)/i; // pieces of a stream, not whole files

const sent = new Map(); // requestId -> {referer, cookie}

function header(list, name) {
  for (const h of list || []) if (h.name.toLowerCase() === name) return h.value || "";
  return "";
}

browser.webRequest.onSendHeaders.addListener(
  (d) => {
    const info = { referer: header(d.requestHeaders, "referer"), cookie: header(d.requestHeaders, "cookie") };
    sent.set(d.requestId, info);
    if (sent.size > 3000) sent.delete(sent.keys().next().value);
    // Pages and frames: remember sign-in for downloads started from them.
    if (d.type === "main_frame" || d.type === "sub_frame") {
      send({ kind: "req", type: d.type, url: d.url, referer: info.referer, cookie: info.cookie });
    }
  },
  { urls: ["<all_urls>"] },
  ["requestHeaders"]
);

browser.webRequest.onHeadersReceived.addListener(
  (d) => {
    const info = sent.get(d.requestId) || { referer: "", cookie: "" };
    sent.delete(d.requestId);
    if (d.statusCode >= 400) return;
    const url = d.url;
    if (SEGMENT.test(url)) return;
    const mime = header(d.responseHeaders, "content-type").toLowerCase();
    let size = parseInt(header(d.responseHeaders, "content-length"), 10) || -1;
    const range = /\/(\d+)\s*$/.exec(header(d.responseHeaders, "content-range"));
    if (range) size = parseInt(range[1], 10);

    let kind = null;
    if (SUB_EXT.test(url) || mime.includes("text/vtt") || mime.includes("subrip") || mime.includes("x-ass")) {
      kind = "sub";
    } else if (
      MEDIA_EXT.test(url) ||
      (mime.startsWith("video/") && !mime.includes("mp2t")) ||
      (mime.startsWith("audio/") && !mime.includes("mp2t")) ||
      mime.includes("mpegurl") ||
      mime.includes("dash+xml")
    ) {
      kind = "media";
    }
    if (!kind) return;
    send({
      kind, url, mime, size,
      referer: info.referer, cookie: info.cookie,
      frame: d.documentUrl || d.originUrl || "",
    });
  },
  { urls: ["<all_urls>"] },
  ["responseHeaders"]
);

// From the page script: players' real resolution/length and subtitle tracks.
browser.runtime.onMessage.addListener((m) => {
  send(m);
});
