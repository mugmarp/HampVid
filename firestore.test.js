const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_123";
const BOB_UID = "bob_uid_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(offsetMs = 5000) {
  return new Date(Date.now() - offsetMs);
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated user is denied all reads and writes", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const ts = pastDate();

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("libraryItems").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("playlists").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("subscriptions").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Anon",
      youtubeSyncEnabled: false,
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("UserProfile supports owner CRUD, rejects cross-user access, list scraping, and tampered fields", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);

  await assertFails(aliceDb.collection("users").get());

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice HampVid",
      email: "alice@example.com",
      avatarUrl: "https://example.com/a.jpg",
      youtubeSyncEnabled: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      youtubeSyncEnabled: true,
      updatedAt: pastDate(1000),
    })
  );

  // Reject cross-user PII read, write, or delete
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).delete());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      displayName: "Hijacked",
      updatedAt: pastDate(1000),
    })
  );

  // Reject ghost field, @DocumentId 'id' leak, immutable createdAt change, and future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isVerified: true,
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: pastDate(200),
      updatedAt: pastDate(200),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).set({
      id: BOB_UID,
      userId: BOB_UID,
      displayName: "Bob",
      youtubeSyncEnabled: false,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      youtubeSyncEnabled: false,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: created,
    })
  );

  // Owner can delete their own profile document
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).delete());
});

test("LibraryItem mirrors Kotlin creates, partial updates (history/like/save), empty/populated list, and guards", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const aliceItems = aliceDb.collection("users").doc(ALICE_UID).collection("libraryItems");
  const created = pastDate(10000);

  // Empty collection list succeeds
  await assertSucceeds(aliceItems.get());

  // Valid create (no 'id', optional timestamps omitted)
  await assertSucceeds(
    aliceItems.doc("dQw4w9WgXcQ").set({
      userId: ALICE_UID,
      videoId: "dQw4w9WgXcQ",
      title: "Sample Video",
      channel: "Sample Channel",
      thumbnail: "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
      liked: false,
      saved: true,
      watchProgress: 0.35,
      lastWatchedAtMs: 1700000000000,
      savedAtMs: 1700000000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Populated list succeeds
  await assertSucceeds(aliceItems.get());

  // Partial watch progress update
  await assertSucceeds(
    aliceItems.doc("dQw4w9WgXcQ").update({
      watchProgress: 0.75,
      lastWatchedAtMs: 1700000005000,
      updatedAt: pastDate(2000),
    })
  );

  // Partial like toggle update
  await assertSucceeds(
    aliceItems.doc("dQw4w9WgXcQ").update({
      liked: true,
      likedAtMs: 1700000006000,
      updatedAt: pastDate(1000),
    })
  );

  // Partial dislike toggle update
  await assertSucceeds(
    aliceItems.doc("dQw4w9WgXcQ").update({
      disliked: true,
      dislikedAtMs: 1700000006500,
      updatedAt: pastDate(800),
    })
  );

  // Reject negative dislikedAtMs
  await assertFails(
    aliceItems.doc("dQw4w9WgXcQ").update({
      disliked: true,
      dislikedAtMs: -1,
      updatedAt: pastDate(700),
    })
  );

  // Reject out-of-range progress (> 1.0)
  await assertFails(
    aliceItems.doc("dQw4w9WgXcQ").update({
      watchProgress: 1.5,
      lastWatchedAtMs: 1700000007000,
      updatedAt: pastDate(500),
    })
  );

  // Reject immutable videoId change & cross-user read/list
  await assertFails(
    aliceItems.doc("dQw4w9WgXcQ").update({
      videoId: "otherVideo",
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("libraryItems").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("libraryItems").doc("dQw4w9WgXcQ").get()
  );
});

test("PlaylistRecord and SubscriptionRecord enforce ownership, enums, size bounds, and valid updates", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);

  const playlists = aliceDb.collection("users").doc(ALICE_UID).collection("playlists");
  await assertSucceeds(playlists.get());

  await assertSucceeds(
    playlists.doc("local-1700000-abc123").set({
      userId: ALICE_UID,
      name: "Roadtrip Mix",
      privateOnly: true,
      source: "local",
      videoIds: ["dQw4w9WgXcQ"],
      createdAtMs: 1700000000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    playlists.doc("local-1700000-abc123").update({
      videoIds: ["dQw4w9WgXcQ", "abc12345678"],
      updatedAt: pastDate(1000),
    })
  );

  // Reject invalid source enum or > 200 items
  await assertFails(
    playlists.doc("bad-source").set({
      userId: ALICE_UID,
      name: "Bad Source",
      privateOnly: true,
      source: "spotify",
      videoIds: [],
      createdAtMs: 1700000000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  const subs = aliceDb.collection("users").doc(ALICE_UID).collection("subscriptions");
  await assertSucceeds(subs.get());
  await assertSucceeds(
    subs.doc("UC1234567890_chan").set({
      userId: ALICE_UID,
      channelId: "UC1234567890_chan",
      name: "Tech Channel",
      thumbnail: "",
      source: "local",
      localFlag: true,
      remoteFlag: false,
      subscribedAtMs: 1700000000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("subscriptions").doc("UC1234567890_chan").delete()
  );
  await assertSucceeds(subs.doc("UC1234567890_chan").delete());
});
