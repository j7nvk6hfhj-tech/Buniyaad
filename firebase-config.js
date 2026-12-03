// Dhaam Buniyaad: your Firebase project's settings. This is the only file you fill in.
// These values are not secret (every website that uses Firebase shows them); the security rules protect the data.
self.BUNIYAAD_CONFIG = {
  // Firebase console → Project settings (gear icon) → General → Your apps → the Web app → "SDK setup and configuration" → Config.
  // Copy the six values from there into the quotes below.
  firebase: {
    apiKey: "AIzaSyBn46BAT-e7PkEPpBJR3xuNqDKqZP5R_U8",
    authDomain: "dhaam-buniyaad.firebaseapp.com",
    projectId: "dhaam-buniyaad",
    storageBucket: "dhaam-buniyaad.firebasestorage.app",
    messagingSenderId: "1097753227610",
    appId: "1:1097753227610:web:12c85f5bf9996272968363"
  },

  // The Owner's Gmail address, in small letters. It must be the same in firebase/firestore.rules and firebase/storage.rules.
  ownerEmail: "niketsharma@dhaamsolutions.in",

  // Firebase console → Project settings → Cloud Messaging → Web Push certificates → "Generate key pair". Copy the key here.
  vapidKey: "BGTD0m9mAc5kafHRb2QT5ZCO8wTc0elSgXF9VBINn9RaiNKnn6lQGXOmvxxVPW5YHre95eaRT6FUkVCpJND0q0U",

  // Google Maps for the Coverage and My visits maps (Google Cloud → APIs & Services → Credentials). Limited to this website
  // and the Maps JavaScript API, so it is safe to show here. Remove it to go back to the plain map.
  mapsKey: "AIzaSyAtTSN9lGVhO8RtWiwWsMDYxIxE6Uv4XZc",

  // How far back each phone loads attendance, visits, selfies and location records (older ones stay in the database).
  daysStaff: 120,
  daysOthers: 70
};
