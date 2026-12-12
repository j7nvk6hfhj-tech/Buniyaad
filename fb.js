// Dhaam Buniyaad: connects the app to Firebase (Google sign-in, database, photo storage, phone notifications).
// You don't need to change anything here. Your project's settings go in firebase-config.js.
import { initializeApp } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-app.js";
import { getAuth, GoogleAuthProvider, signInWithPopup, signInWithRedirect, getRedirectResult, onAuthStateChanged, signOut as fbSignOut }
  from "https://www.gstatic.com/firebasejs/10.14.1/firebase-auth.js";
import { initializeFirestore, persistentLocalCache, persistentMultipleTabManager, doc, getDoc, setDoc, deleteDoc,
         collection, query, where, onSnapshot, arrayUnion } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-firestore.js";
import { getStorage, ref, uploadBytes, getDownloadURL } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-storage.js";
import { getMessaging, getToken, isSupported } from "https://www.gstatic.com/firebasejs/10.14.1/firebase-messaging.js";

const C = self.BUNIYAAD_CONFIG || {};
const app = initializeApp(C.firebase);
const auth = getAuth(app);
let db;
try {
  // Keeps a copy on the phone, so the app opens and works without internet and sends changes later
  db = initializeFirestore(app, { localCache: persistentLocalCache({ tabManager: persistentMultipleTabManager() }), ignoreUndefinedProperties: true });
} catch (e) {
  console.warn("[fb] offline copy not available on this browser", e);
  db = initializeFirestore(app, { ignoreUndefinedProperties: true });
}
const storage = getStorage(app);
const provider = new GoogleAuthProvider();
provider.setCustomParameters({ prompt: "select_account" });
getRedirectResult(auth).catch((e) => console.warn("[fb] redirect sign-in", e));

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
  signOut() { return fbSignOut(auth); },
  async get(path) {
    const s = await getDoc(doc(db, path));
    return s.exists() ? s.data() : null;
  },
  listen(colPath, wh, onChanges, onError) {
    let q = collection(db, colPath);
    if (wh && wh.length) q = query(q, ...wh.map(([f, op, v]) => where(f, op, v)));
    return onSnapshot(q, (snap) => {
      const ch = snap.docChanges().map((c) => ({ type: c.type, id: c.doc.id, data: c.type === "removed" ? null : c.doc.data() }));
      onChanges(ch, { fromCache: snap.metadata.fromCache });
    }, (e) => onError && onError(e));
  },
  set(path, data) { return setDoc(doc(db, path), data); },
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
