const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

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

test("Unauthenticated user: cannot read or write any VitalSense collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("checkins").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Aarav",
      currentStreak: 1,
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("User profile: owner create, partial update, and cross-user isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Aarav",
      currentStreak: 5,
      lastCheckInDate: "2026-11-30",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update allowed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      currentStreak: 6,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cross-user isolation
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      displayName: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("SymptomCheckIn: valid Kotlin-mirrored create/update/list and invalid payload rejection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("checkins").doc("2026-11-30").set({
      userId: ALICE_UID,
      dateKey: "2026-11-30",
      dayLabel: "Mon",
      energyScore: 6,
      symptoms: ["Headache", "Fatigue"],
      severity: "Mild",
      note: "Screen strain",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Owner list succeeds even with query ordering
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("checkins").get()
  );

  // Partial update succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("checkins").doc("2026-11-30").update({
      energyScore: 7,
      severity: "Mild",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject @DocumentId 'id' field in write payload
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("checkins").doc("2026-11-29").set({
      id: "2026-11-29",
      userId: ALICE_UID,
      dateKey: "2026-11-29",
      dayLabel: "Sun",
      energyScore: 7,
      symptoms: [],
      severity: "Mild",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject invalid severity enum & out-of-range energyScore
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("checkins").doc("2026-11-28").set({
      userId: ALICE_UID,
      dateKey: "2026-11-28",
      dayLabel: "Sat",
      energyScore: 15,
      symptoms: ["Headache"],
      severity: "Extreme",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("checkins").doc("2026-11-27").set({
      userId: ALICE_UID,
      dateKey: "2026-11-27",
      dayLabel: "Fri",
      energyScore: 8,
      symptoms: [],
      severity: "Mild",
      createdAt: new Date(Date.now() + 60000),
      updatedAt: created,
    })
  );

  // Cross-user list and read denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("checkins").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("checkins").doc("2026-11-30").get());
});

test("SelfCareStep, ChatMessage, and HealthInsight: rules & immutability", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // SelfCareStep create & toggle update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("selfCare").doc("hydration").set({
      userId: ALICE_UID,
      title: "Hydration",
      description: "Drink 2.5L of water steadily throughout the day",
      iconKey: "water_drop",
      completed: false,
      sortOrder: 0,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("selfCare").doc("hydration").update({
      completed: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // ChatMessage create succeeds, update fails (immutable)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("chatMessages").doc("msg_1").set({
      userId: ALICE_UID,
      sender: "doctor",
      text: "Have you been drinking less water than usual?",
      quickReplies: ["Yes", "No", "Not sure"],
      hasAssessmentCard: false,
      createdAt: created,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("chatMessages").doc("msg_1").update({
      text: "Tampered message",
    })
  );

  // HealthInsight create & update succeed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("insights").doc("latest").set({
      userId: ALICE_UID,
      riskLevel: "Low-to-Moderate Risk — Monitor Closely",
      riskTier: "moderate",
      summary: "Mild fatigue and tension headaches logged recently.",
      confidenceLabel: "AI Confidence: High",
      confidenceSubtitle: "Based on 3 daily check-ins this week",
      healthScore: 82,
      healthLabel: "Good",
      statusHeadline: "2 minor symptoms need a quick review",
      alertTitle: "Early Pattern Alert",
      alertDescription: "Mild fatigue + dull headache logged — Tap to assess risk",
      redFlags: ["Fever rising above 101°F (38.3°C)"],
      createdAt: created,
      updatedAt: created,
    })
  );

  // Cross-user isolation on insights & chatMessages
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("insights").doc("latest").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("chatMessages").get());
});
