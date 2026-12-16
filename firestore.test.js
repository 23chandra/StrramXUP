const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_creator_1";
const BOB_UID = "bob_guest_2";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

test("Unauthenticated users are denied across user collections and guest rooms", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("destinations").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("scenes").get());
  await assertFails(unauthDb.collection("guest_rooms").doc("ROOM42").get());
});

test("Owner can create, update, and list destinations and scenes without @DocumentId id key", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("destinations").doc("yt_main").set({
      userId: ALICE_UID,
      platform: "YOUTUBE",
      label: "Main YouTube",
      rtmpUrl: "rtmp://a.rtmp.youtube.com/live2",
      enabled: true,
      streamKeyAlias: "key_yt_main",
      hasStoredKey: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("destinations").doc("yt_main").update({
      enabled: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("destinations").get()
  );

  // Reject extra `id` field or ghost field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("destinations").doc("yt_bad").set({
      id: "yt_bad",
      userId: ALICE_UID,
      platform: "YOUTUBE",
      label: "Bad",
      rtmpUrl: "rtmp://a.rtmp.youtube.com/live2",
      enabled: true,
      streamKeyAlias: "key_bad",
      hasStoredKey: false,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("destinations").doc("yt_main").update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );
});

test("Cross-user isolation blocks Bob from reading or writing Alice studio records", async () => {
  const ts = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(ALICE_UID).collection("scenes").doc("scene_1").set({
      userId: ALICE_UID,
      name: "Main Cam",
      captureMode: "CAMERA_FRONT",
      pipX: 0.72,
      pipY: 0.12,
      pipScale: 0.28,
      chromaKeyEnabled: false,
      chromaColorHex: "#00FF00",
      chromaSimilarity: 0.35,
      chromaSmoothness: 0.15,
      virtualBackgroundId: "none",
      createdAt: ts,
      updatedAt: ts,
    });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("scenes").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("scenes").doc("scene_1").update({ name: "Hijacked" }));
});

test("Schedules terminal locking and analytics immutability", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("schedules").doc("sched_1").set({
      userId: ALICE_UID,
      title: "Evening Ranked Stream",
      platformSummary: "YouTube + Twitch",
      scheduledEpochMs: Date.now() + 3600000,
      notifyMinutesBefore: 15,
      status: "UPCOMING",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("schedules").doc("sched_1").update({
      status: "COMPLETED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Terminal status cannot be reopened
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("schedules").doc("sched_1").update({
      status: "UPCOMING",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("analytics").doc("sess_1").set({
      userId: ALICE_UID,
      title: "Evening Ranked Stream",
      platforms: ["YOUTUBE", "TWITCH"],
      durationSeconds: 1840,
      avgFps: 59.4,
      peakBitrateKbps: 6500,
      droppedFrames: 4,
      peakViewers: 412,
      peakTempCelsius: 39.5,
      batteryDeltaPercent: -14,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Analytics cannot be updated after creation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("analytics").doc("sess_1").update({
      peakViewers: 9999,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Guest room lifecycle allows host creation, guest join by code, and rejects unfiltered list", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("guest_rooms").doc("STRM99").set({
      hostUid: ALICE_UID,
      hostName: "Alice",
      roomCode: "STRM99",
      status: "OPEN",
      guestAudioMuted: false,
      guestVideoEnabled: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Bob can look up room by exact code and join
  await assertSucceeds(bobDb.collection("guest_rooms").doc("STRM99").get());
  await assertSucceeds(
    bobDb.collection("guest_rooms").doc("STRM99").update({
      guestUid: BOB_UID,
      guestName: "Bob",
      status: "ACTIVE",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Unfiltered list on guest_rooms fails; host-scoped list succeeds
  await assertFails(bobDb.collection("guest_rooms").get());
  await assertSucceeds(aliceDb.collection("guest_rooms").where("hostUid", "==", ALICE_UID).get());
});
