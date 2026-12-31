const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const HOST_UID = "host_alice_123";
const GUEST_UID = "guest_bob_456";
const STRANGER_UID = "stranger_eve_789";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function memberState(alias, roomName = "Quarto", roomIndex = 0) {
  return {
    alias,
    roomName,
    roomIndex,
    posX: 0.0,
    posY: 0.0,
    voiceLevel: 0.0,
    stepRate: 0.0,
    torchOn: false,
    peerLanIp: "192.168.1.10",
    peerPort: 47392,
  };
}

function initialRoomPayload(hostUid, code = "OCU742") {
  const ts = new Date(Date.now() - 5000);
  return {
    hostUid,
    code,
    status: "lobby",
    intensity: "MEDIUM",
    roomNames: ["Quarto", "Sala", "Corredor", "Cozinha"],
    memberUids: [hostUid],
    memberData: {
      [hostUid]: memberState("Alice", "Quarto", 0),
    },
    presenceRoom: "Corredor",
    presenceMode: "ROAMING",
    presenceTension: 0.15,
    presenceTargetUid: "",
    presenceEventType: "NONE",
    presenceEventSeq: 0,
    presenceEventAzimuth: 180.0,
    presenceEventRoom: "Corredor",
    createdAt: ts,
    updatedAt: ts,
  };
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

test("Unauthenticated users cannot read, list, or create rooms", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("rooms").doc("OCU742").get());
  await assertFails(unauthDb.collection("rooms").get());
  await assertFails(unauthDb.collection("rooms").doc("OCU742").set(initialRoomPayload(HOST_UID)));
});

test("Host creates valid lobby room and member joins by room code", async () => {
  const hostDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const guestDb = testEnv.authenticatedContext(GUEST_UID).firestore();

  await assertSucceeds(hostDb.collection("rooms").doc("OCU742").set(initialRoomPayload(HOST_UID)));

  // Guest can fetch lobby doc by exact 6-char room code
  await assertSucceeds(guestDb.collection("rooms").doc("OCU742").get());

  // Guest joins room updating only memberUids, memberData[guestUid], and updatedAt
  await assertSucceeds(
    guestDb.collection("rooms").doc("OCU742").update({
      memberUids: [HOST_UID, GUEST_UID],
      [`memberData.${GUEST_UID}`]: memberState("Bob", "Sala", 1),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Guest cannot overwrite Host's memberData entry
  await assertFails(
    guestDb.collection("rooms").doc("OCU742").update({
      [`memberData.${HOST_UID}`]: memberState("Hacked", "Sala", 1),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Host starts room, syncs presence, members update own state, stranger locked out", async () => {
  const hostDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const guestDb = testEnv.authenticatedContext(GUEST_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(STRANGER_UID).firestore();

  await assertSucceeds(hostDb.collection("rooms").doc("ABC123").set(initialRoomPayload(HOST_UID, "ABC123")));
  await assertSucceeds(
    guestDb.collection("rooms").doc("ABC123").update({
      memberUids: [HOST_UID, GUEST_UID],
      [`memberData.${GUEST_UID}`]: memberState("Bob", "Sala", 1),
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Host starts session with server timestamp
  await assertSucceeds(
    hostDb.collection("rooms").doc("ABC123").update({
      status: "started",
      startedAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Stranger cannot read active room
  await assertFails(strangerDb.collection("rooms").doc("ABC123").get());

  // Unfiltered list fails
  await assertFails(guestDb.collection("rooms").get());

  // Filtered memberUids list succeeds
  await assertSucceeds(
    guestDb.collection("rooms").where("memberUids", "array-contains", GUEST_UID).get()
  );

  // Guest updates own sensor/voice telemetry
  await assertSucceeds(
    guestDb.collection("rooms").doc("ABC123").update({
      [`memberData.${GUEST_UID}`]: {
        alias: "Bob",
        roomName: "Corredor",
        roomIndex: 2,
        posX: 1.5,
        posY: 3.2,
        voiceLevel: 0.72,
        stepRate: 1.8,
        torchOn: true,
        peerLanIp: "192.168.1.12",
        peerPort: 47392,
      },
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Guest cannot mutate presence state
  await assertFails(
    guestDb.collection("rooms").doc("ABC123").update({
      presenceRoom: "Quarto",
      presenceEventSeq: 1,
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Host updates presence event
  await assertSucceeds(
    hostDb.collection("rooms").doc("ABC123").update({
      presenceRoom: "Corredor",
      presenceMode: "APPROACHING",
      presenceTension: 0.85,
      presenceTargetUid: GUEST_UID,
      presenceEventType: "FOOTSTEPS",
      presenceEventSeq: 1,
      presenceEventAzimuth: 92.5,
      presenceEventRoom: "Corredor",
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Host ends room -> terminal state blocks further mutations
  await assertSucceeds(
    hostDb.collection("rooms").doc("ABC123").update({
      status: "ended",
      updatedAt: new Date(Date.now() - 200),
    })
  );

  await assertFails(
    hostDb.collection("rooms").doc("ABC123").update({
      presenceTension: 0.1,
      updatedAt: new Date(Date.now() - 100),
    })
  );
});

test("Rejects invalid room codes, future timestamps, extra fields, and immutable mutations", async () => {
  const hostDb = testEnv.authenticatedContext(HOST_UID).firestore();

  // Bad room code format
  await assertFails(hostDb.collection("rooms").doc("bad").set(initialRoomPayload(HOST_UID, "bad")));

  // Future timestamp rejected
  const futurePayload = initialRoomPayload(HOST_UID, "FUT999");
  futurePayload.createdAt = new Date(Date.now() + 60000);
  futurePayload.updatedAt = new Date(Date.now() + 60000);
  await assertFails(hostDb.collection("rooms").doc("FUT999").set(futurePayload));

  // Extra ghost field rejected
  const ghostPayload = initialRoomPayload(HOST_UID, "GST888");
  ghostPayload.isAdmin = true;
  await assertFails(hostDb.collection("rooms").doc("GST888").set(ghostPayload));

  // Immutable hostUid change rejected
  await assertSucceeds(hostDb.collection("rooms").doc("IMM777").set(initialRoomPayload(HOST_UID, "IMM777")));
  await assertFails(
    hostDb.collection("rooms").doc("IMM777").update({
      hostUid: GUEST_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});
