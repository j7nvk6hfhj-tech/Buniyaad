// Dhaam Buniyaad: connects the app to Firebase (Google sign-in, database, photo storage, phone notifications).
// You don't need to change anything here. Your project's settings go in firebase-config.js.
import { initializeApp } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-app.js";
import { getAuth, GoogleAuthProvider, signInWithPopup, signInWithRedirect, getRedirectResult, signInWithCredential, onAuthStateChanged, signOut as fbSignOut }
  from "https://www.gstatic.com/firebasejs/10.14.1/firebase-auth.js";
import { initializeFirestore, persistentLocalCache, persistentMultipleTabManager, doc, getDoc, getDocFromServer, setDoc, deleteDoc,
         collection, query, where, onSnapshot, arrayUnion, getDocs, getDocsFromCache, serverTimestamp, Timestamp, CACHE_SIZE_UNLIMITED } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-firestore.js";
import { getStorage, ref, uploadBytes, getDownloadURL } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-storage.js";
import { getMessaging, getToken, isSupported } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-messaging.js";

const C = self.BUNIYAAD_CONFIG || {};
const app = initializeApp(C.firebase);
const auth = getAuth(app);
let db;
try {
  // Keeps a copy on the phone, so the app opens and works without internet and sends changes later
  // The phone's copy is never trimmed by size: the app reads from it on every open and asks Google only for what changed
  db = initializeFirestore(app, { localCache: persistentLocalCache({ tabManager: persistentMultipleTabManager(), cacheSizeBytes: CACHE_SIZE_UNLIMITED }), ignoreUndefinedProperties: true });
  window.FBX_CACHE = true;
} catch (e) {
  console.warn("[fb] offline copy not available on this browser", e);
  db = initializeFirestore(app, { ignoreUndefinedProperties: true });
}
const storage = getStorage(app);
const provider = new GoogleAuthProvider();
provider.setCustomParameters({ prompt: "select_account" });
if (!self.BNYApp) getRedirectResult(auth).catch((e) => console.warn("[fb] redirect sign-in", e));

// _at is Google's save time; the app works with it in milliseconds
const plain = (d) => { if (d && d._at && typeof d._at.toMillis === "function") d._at = d._at.toMillis(); else if (d && d._at === null) delete d._at; return d; };
function mkQuery(colPath, wh) {
  let q = collection(db, colPath);
  if (wh && wh.length) q = query(q, ...wh.map(([f, op, v]) => where(f, op, f === "_at" && typeof v === "number" ? Timestamp.fromMillis(v) : v)));
  return q;
}
window.FBX = {
  onAuth(cb) {
    onAuthStateChanged(auth, (u) => cb(u ? { email: u.email, uid: u.uid, name: u.displayName || "" } : null));
  },
  async signIn() {
    try {
      await signInWithPopup(auth, provider);
    } catch (e) {
      const c = (e && e.code) || "";
      if (c === "auth/popup-blocked" || c === "auth/operation-not-supported-in-this-environment" || c === "auth/web-storage-unsupported") {
        return signInWithRedirect(auth, provider);
      }
      throw e;
    }
  },
  // The Android app signs in with Google itself (Google blocks sign-in pages inside apps) and hands over the token
  signInWithIdToken(idToken) { return signInWithCredential(auth, GoogleAuthProvider.credential(idToken)); },
  signOut() { return fbSignOut(auth); },
  // Every record in a list, once (used for past days of Reps on map)
  async getAll(colPath) {
    const snap = await getDocs(collection(db, colPath));
    return snap.docs.map((d) => Object.assign({ _id: d.id }, plain(d.data())));
  },
  async get(path) {
    const s = await getDoc(doc(db, path));
    return s.exists() ? s.data() : null;
  },
  listen(colPath, wh, onChanges, onError) {
    // includeMetadataChanges: Google also says "your copy is up to date" when nothing changed, so the app knows a full load finished
    let lastFromCache = null;
    return onSnapshot(mkQuery(colPath, wh), { includeMetadataChanges: true }, (snap) => {
      const ch = snap.docChanges().map((c) => ({ type: c.type, id: c.doc.id, data: c.type === "removed" ? null : plain(c.doc.data()) }));
      const fc = snap.metadata.fromCache;
      if (!ch.length && fc === lastFromCache) return;          // only a pending-write flag changed: nothing for the app
      lastFromCache = fc;
      onChanges(ch, { fromCache: fc });
    }, (e) => onError && onError(e));
  },
  // What this phone already holds for a query, without asking Google (costs no reads)
  async fromCache(colPath, wh) {
    if (!window.FBX_CACHE) throw new Error("no-cache");
    const snap = await getDocsFromCache(mkQuery(colPath, wh));
    return snap.docs.map((d) => ({ id: d.id, data: plain(d.data()) }));
  },
  // Ask Google whether a record still exists (also clears a deleted one from the phone's copy)
  async exists(path) { const s = await getDocFromServer(doc(db, path)); return s.exists(); },
  // Every record carries the time Google saved it (_at), so a phone can ask for only what changed
  set(path, data) { return setDoc(doc(db, path), Object.assign({}, data, { _at: serverTimestamp() })); },
  del(path) { return deleteDoc(doc(db, path)); },
  async upload(path, blob, meta) {
    const r = ref(storage, path);
    await uploadBytes(r, blob, Object.assign({ contentType: blob.type || "application/octet-stream" }, meta || {}));
    return getDownloadURL(r);
  },
  async pushToken(vapidKey, reg) {
    if (!(await isSupported())) return null;
    return getToken(getMessaging(app), { vapidKey, serviceWorkerRegistration: reg });
  },
  addToken(uid, token) {
    return setDoc(doc(db, "tokens/" + uid), { list: arrayUnion(token), at: Date.now() }, { merge: true });
  }
};
window.dispatchEvent(new Event("fbx-ready"));
