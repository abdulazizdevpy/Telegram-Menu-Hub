const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";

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

test("Client app can read single /bot/data menu document without authentication", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("bot").doc("data").set({
      bot_state: "active",
      main_posts: [],
      buttons: [{ name: "Courses", sub_buttons: [], posts: [], hidden: false }],
      buttons_layout: {},
      buttons_layout_user: { "[]": [1] },
    });
  });

  const clientDb = testEnv.unauthenticatedContext().firestore();
  await assertSucceeds(clientDb.collection("bot").doc("data").get());
});

test("Client app is denied from listing /bot, reading other docs, or writing anywhere in Firestore", async () => {
  const clientDb = testEnv.unauthenticatedContext().firestore();
  const signedInDb = testEnv
    .authenticatedContext("any_user", { email: "user@example.com", email_verified: true })
    .firestore();

  // Cannot list bot collection or read other doc IDs
  await assertFails(clientDb.collection("bot").get());
  await assertFails(clientDb.collection("bot").doc("other").get());

  // Cannot write /bot/data from client (external bot server uses Admin SDK)
  const payload = {
    bot_state: "active",
    main_posts: [],
    buttons: [],
    buttons_layout: {},
    buttons_layout_user: {},
  };
  await assertFails(clientDb.collection("bot").doc("data").set(payload));
  await assertFails(signedInDb.collection("bot").doc("data").set(payload));
  await assertFails(signedInDb.collection("bot").doc("data").delete());

  // Cannot access any other collection
  await assertFails(clientDb.collection("users").doc("u1").get());
  await assertFails(signedInDb.collection("media_stats").get());
});
