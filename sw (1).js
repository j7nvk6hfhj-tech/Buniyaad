// Dhaam Buniyaad service worker: lets the app open without internet, and shows phone notifications.
const CACHE = "buniyaad-v8";
const SHELL = ["./", "./index.html", "./fb.js", "./firebase-config.js", "./manifest.webmanifest",
               "./icons/icon-192.png", "./icons/icon-512.png", "./icons/badge-96.png"];

importScripts("https://www.gstatic.com/firebasejs/10.14.1/firebase-app-compat.js");
importScripts("https://www.gstatic.com/firebasejs/10.14.1/firebase-messaging-compat.js");
importScripts("./firebase-config.js");
try {
  firebase.initializeApp(self.BUNIYAAD_CONFIG.firebase);
  const messaging = firebase.messaging();
  // Messages carry a "notification" part, which Firebase shows by itself when the app is closed or in the background.
  messaging.onBackgroundMessage(() => {});
} catch (e) { console.warn("[sw] notifications not set up", e); }

self.addEventListener("install", (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting()));
});
self.addEventListener("activate", (e) => {
  e.waitUntil(caches.keys().then((ks) => Promise.all(ks.filter((k) => k !== CACHE).map((k) => caches.delete(k)))).then(() => self.clients.claim()));
});
self.addEventListener("fetch", (e) => {
  const req = e.request, u = new URL(req.url);
  if (req.method !== "GET") return;
  if (/\.mp4$/.test(u.pathname)) return;   // videos stream straight from the site
  // Database, sign-in and photo traffic always go straight to Google
  if (/firestore\.googleapis|identitytoolkit|securetoken|firebasestorage|googleapis\.com\/(v0|upload)|fcmregistrations|firebaseinstallations/.test(u.href)) return;
  // The app itself: newest version when online, saved copy when offline
  if (req.mode === "navigate" || (u.origin === location.origin && /\.(html|js|webmanifest)$|\/$/.test(u.pathname))) {
    e.respondWith(fetch(u.href, { cache: "no-cache", credentials: "same-origin" }).then((r) => { const c = r.clone(); caches.open(CACHE).then((x) => x.put(req, c)); return r; })
      .catch(() => caches.match(req).then((r) => r || caches.match("./index.html"))));
    return;
  }
  // Fixed-version libraries, fonts, icons and face-matching files: saved after the first download
  if (/gstatic\.com\/firebasejs|cdn\.jsdelivr\.net|fonts\.(googleapis|gstatic)\.com/.test(u.href) || u.origin === location.origin) {
    e.respondWith(caches.match(req).then((hit) => hit || fetch(req).then((r) => {
      if (r && (r.ok || r.type === "opaque")) { const c = r.clone(); caches.open(CACHE).then((x) => x.put(req, c)); }
      return r;
    })));
  }
});
self.addEventListener("notificationclick", (e) => {
  e.notification.close();
  e.waitUntil(self.clients.matchAll({ type: "window", includeUncontrolled: true }).then((ws) => {
    for (const w of ws) if ("focus" in w) return w.focus();
    return self.clients.openWindow("./");
  }));
});
