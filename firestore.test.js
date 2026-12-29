const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_user_123";
const BOB_UID = "bob_user_456";
const ADMIN_UID = "admin_uid_001";
const ADMIN_EMAIL = "abdulazizdevpy@gmail.com";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

test("Unauthenticated user: denied from reading or writing bot/data, media_stats, and users", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("bot").doc("data").get());
  await assertFails(unauthDb.collection("media_stats").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
});

test("Bot data (/bot/data): verified admin can write, signed-in user can read, non-admin and unverified email cannot write", async () => {
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, { email: ADMIN_EMAIL, email_verified: true })
    .firestore();
  const spoofedAdminDb = testEnv
    .authenticatedContext("spoof_uid", { email: ADMIN_EMAIL, email_verified: false })
    .firestore();
  const aliceDb = testEnv
    .authenticatedContext(ALICE_UID, { email: "alice@example.com", email_verified: true })
    .firestore();

  const validBotPayload = {
    bot_state: "active",
    main_posts: [],
    buttons: [],
    buttons_layout: {},
    buttons_layout_user: {},
    updatedAt: new Date(Date.now() - 1000),
  };

  // Spoofed unverified admin email must be rejected
  await assertFails(spoofedAdminDb.collection("bot").doc("data").set(validBotPayload));

  // Regular user cannot write bot/data
  await assertFails(aliceDb.collection("bot").doc("data").set(validBotPayload));

  // Verified admin can create and update bot/data
  await assertSucceeds(adminDb.collection("bot").doc("data").set(validBotPayload));

  // Signed-in user can get bot/data, but cannot list bot collection
  await assertSucceeds(aliceDb.collection("bot").doc("data").get());
  await assertFails(aliceDb.collection("bot").get());

  // Shadow field injection rejected even for admin
  await assertFails(
    adminDb.collection("bot").doc("data").set({
      ...validBotPayload,
      shadowField: "injected",
    })
  );
});

test("Media stats (/media_stats/{statId}): users can track +1 plays/downloads; only verified admin can list stats", async () => {
  const aliceDb = testEnv
    .authenticatedContext(ALICE_UID, { email: "alice@example.com", email_verified: true })
    .firestore();
  const adminDb = testEnv
    .authenticatedContext(ADMIN_UID, { email: ADMIN_EMAIL, email_verified: true })
    .firestore();
  const spoofedDb = testEnv
    .authenticatedContext("spoof_uid", { email: ADMIN_EMAIL, email_verified: false })
    .firestore();

  const statId = "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678";
  const created = new Date(Date.now() - 5000);

  // Create with initial playCount = 1 succeeds
  await assertSucceeds(
    aliceDb.collection("media_stats").doc(statId).set({
      fileId: "AwACAgIAAxkBAAM1",
      title: "Welcome Audio",
      mediaType: "audio",
      playCount: 1,
      downloadCount: 0,
      lastPlayedBy: ALICE_UID,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Increment playCount by 1 succeeds
  await assertSucceeds(
    aliceDb.collection("media_stats").doc(statId).update({
      playCount: 2,
      lastPlayedBy: ALICE_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Arbitrary jump (+99) fails for normal user
  await assertFails(
    aliceDb.collection("media_stats").doc(statId).update({
      playCount: 101,
      lastPlayedBy: ALICE_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Regular user and unverified admin cannot list stats
  await assertFails(aliceDb.collection("media_stats").get());
  await assertFails(spoofedDb.collection("media_stats").get());

  // Verified admin can list all stats
  await assertSucceeds(adminDb.collection("media_stats").get());
});

test("User profiles (/users/{userId}): strict owner isolation and shadow field guard", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      telegramVerified: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Owner can update allowed fields
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      telegramId: "123456789",
      telegramUsername: "alice_tg",
      telegramVerified: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Cross-user read & write denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      displayName: "Hacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Self-assigned role/admin field denied
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Future timestamp denied
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Future Alice",
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});
