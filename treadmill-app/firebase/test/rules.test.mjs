// Firestore security rules tests. Run with `npm test` (starts the emulator).
// Each write mirrors what the Android app sends (see FirestoreTreadmillRepository / SyncManager).
import { readFileSync } from 'node:fs';
import { after, before, beforeEach, describe, test } from 'node:test';
import { assertFails, assertSucceeds, initializeTestEnvironment } from '@firebase/rules-unit-testing';
import {
  Timestamp, arrayRemove, arrayUnion, collection, deleteDoc, doc, getDoc, getDocs, increment,
  serverTimestamp, setDoc, updateDoc, writeBatch,
} from 'firebase/firestore';

const BLE = 'C4:F1:03:0B:5D:E1';
const BLE_KEY = 'C4F1030B5DE1';
let env;

const db = (uid) => (uid ? env.authenticatedContext(uid) : env.unauthenticatedContext()).firestore();

function treadmill(owner, extra = {}) {
  return {
    name: 'Giro', bleDeviceId: BLE, protocol: 'FTMS', ownerUid: owner, authorizedUserUids: [owner],
    totalDistanceKm: 0, lastLubricationKm: 0, lubricationIntervalKm: 300, lastBeltChangeKm: 0, beltChangeIntervalKm: 2500,
    minSpeedKmh: 1, maxSpeedKmh: 15, createdAt: serverTimestamp(), updatedAt: serverTimestamp(), ...extra,
  };
}

/** Seeds treadmills/t1 owned by alice (members: alice, bob) with 120 km, bypassing rules. */
async function seed() {
  await env.withSecurityRulesDisabled(async (ctx) => {
    const f = ctx.firestore();
    await setDoc(doc(f, 'treadmills/t1'), { ...treadmill('alice'), authorizedUserUids: ['alice', 'bob'], totalDistanceKm: 120 });
    await setDoc(doc(f, `deviceIndex/${BLE_KEY}`), { treadmillId: 't1' });
    await setDoc(doc(f, 'treadmills/t2'), { ...treadmill('mallory'), bleDeviceId: 'AA:AA:AA:AA:AA:AA' });
    await setDoc(doc(f, 'users/bob/shoes/s1'), { name: 'Pegasus', currentKm: 10, isActive: true, isDefault: true });
  });
}

before(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-treadcoach',
    firestore: { rules: readFileSync(new URL('../firestore.rules', import.meta.url), 'utf8') },
  });
});
after(async () => env?.cleanup());
beforeEach(async () => {
  await env.clearFirestore();
  await seed();
});

describe('register', () => {
  test('owner creates treadmill and device index in one batch', async () => {
    const f = db('carol');
    const b = writeBatch(f);
    b.set(doc(f, 'treadmills/new1'), { ...treadmill('carol'), bleDeviceId: '11:22:33:44:55:66' });
    b.set(doc(f, 'deviceIndex/112233445566'), { treadmillId: 'new1' });
    await assertSucceeds(b.commit());
  });
  test('cannot create a treadmill owned by someone else or with extra members', async () => {
    await assertFails(setDoc(doc(db('carol'), 'treadmills/x'), treadmill('alice')));
    await assertFails(setDoc(doc(db('carol'), 'treadmills/x'), { ...treadmill('carol'), authorizedUserUids: ['carol', 'dave'] }));
  });
  test('cannot repoint another household\'s BLE id', async () => {
    await assertFails(setDoc(doc(db('mallory'), `deviceIndex/${BLE_KEY}`), { treadmillId: 't2' }));
  });
  test('device index is readable by key, not listable', async () => {
    await assertSucceeds(getDoc(doc(db('carol'), `deviceIndex/${BLE_KEY}`)));
    await assertFails(getDocs(collection(db('carol'), 'deviceIndex')));
  });
});

describe('read', () => {
  test('members read, others do not', async () => {
    await assertSucceeds(getDoc(doc(db('bob'), 'treadmills/t1')));
    await assertFails(getDoc(doc(db('carol'), 'treadmills/t1')));
    await assertFails(getDoc(doc(db(null), 'treadmills/t1')));
  });
});

describe('odometer', () => {
  const add = (uid, km) => updateDoc(doc(db(uid), 'treadmills/t1'), { totalDistanceKm: increment(km), updatedAt: serverTimestamp() });
  test('member adds a workout distance', async () => assertSucceeds(add('bob', 5.2)));
  test('more than 100 km at once is rejected', async () => assertFails(add('bob', 150)));
  test('cannot decrease', async () => assertFails(add('bob', -1)));
  test('non-member cannot add', async () => assertFails(add('carol', 1)));
  test('member cannot change other fields with it', async () => {
    await assertFails(updateDoc(doc(db('bob'), 'treadmills/t1'), { totalDistanceKm: increment(1), lubricationIntervalKm: 9999 }));
  });
});

describe('workout upload batch (SyncManager)', () => {
  test('workout + shoe km + odometer commit together', async () => {
    const f = db('bob');
    const b = writeBatch(f);
    b.set(doc(f, 'users/bob/workouts/w1'), { programName: 'HIIT', distanceKm: 4.2, startedAt: Timestamp.now(), telemetry: [] });
    b.update(doc(f, 'users/bob/shoes/s1'), { currentKm: increment(4.2) });
    b.update(doc(f, 'treadmills/t1'), { totalDistanceKm: increment(4.2), updatedAt: serverTimestamp() });
    await assertSucceeds(b.commit());
  });
  test('the whole batch fails for a non-member treadmill', async () => {
    const f = db('carol');
    const b = writeBatch(f);
    b.set(doc(f, 'users/carol/workouts/w1'), { programName: 'HIIT', distanceKm: 4.2 });
    b.update(doc(f, 'treadmills/t1'), { totalDistanceKm: increment(4.2), updatedAt: serverTimestamp() });
    await assertFails(b.commit());
  });
});

describe('maintenance', () => {
  const confirm = (uid, km, by = uid) => updateDoc(doc(db(uid), 'treadmills/t1'), {
    lastLubricationKm: km, lastLubricationAt: serverTimestamp(), lastLubricationByUid: by, updatedAt: serverTimestamp(),
  });
  test('member confirms lubrication at the current odometer', async () => assertSucceeds(confirm('bob', 120)));
  test('wrong odometer value is rejected', async () => assertFails(confirm('bob', 100)));
  test('cannot sign as another user', async () => assertFails(confirm('bob', 120, 'alice')));
  test('non-member cannot confirm', async () => assertFails(confirm('carol', 120)));
  test('belt change works the same way', async () => {
    await assertSucceeds(updateDoc(doc(db('alice'), 'treadmills/t1'), {
      lastBeltChangeKm: 120, lastBeltChangeAt: serverTimestamp(), lastBeltChangeByUid: 'alice', updatedAt: serverTimestamp(),
    }));
  });
  test('log is append-only and signed by the author', async () => {
    const f = db('bob');
    await assertSucceeds(setDoc(doc(f, 'treadmills/t1/maintenanceLog/e1'), { type: 'LUBRICATION', atKm: 120, performedByUid: 'bob', performedByName: 'Bob', performedAt: serverTimestamp() }));
    await assertFails(setDoc(doc(f, 'treadmills/t1/maintenanceLog/e2'), { type: 'LUBRICATION', atKm: 120, performedByUid: 'alice' }));
    await assertFails(updateDoc(doc(f, 'treadmills/t1/maintenanceLog/e1'), { atKm: 0 }));
    await assertFails(setDoc(doc(db('carol'), 'treadmills/t1/maintenanceLog/e3'), { type: 'LUBRICATION', atKm: 1, performedByUid: 'carol' }));
  });
});

describe('join', () => {
  const join = (uid, proof, who = uid) => updateDoc(doc(db(uid), 'treadmills/t1'), {
    authorizedUserUids: arrayUnion(who), joinProof: proof, updatedAt: serverTimestamp(),
  });
  test('next to the treadmill (BLE id as proof)', async () => assertSucceeds(join('carol', BLE)));
  test('wrong BLE id is rejected', async () => assertFails(join('carol', 'AA:BB:CC:DD:EE:FF')));
  test('cannot add someone else', async () => assertFails(join('carol', BLE, 'dave')));

  test('with a valid invite code', async () => {
    const expires = Timestamp.fromMillis(Date.now() + 48 * 3600e3);
    await assertSucceeds(setDoc(doc(db('bob'), 'inviteCodes/ABC234'), { treadmillId: 't1', treadmillName: 'Giro', createdBy: 'bob', expiresAt: expires }));
    await assertSucceeds(getDoc(doc(db('carol'), 'inviteCodes/ABC234')));
    await assertFails(getDocs(collection(db('carol'), 'inviteCodes')));
    await assertSucceeds(join('carol', 'ABC234'));
  });
  test('expired or foreign codes are rejected', async () => {
    await env.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), 'inviteCodes/OLD999'), { treadmillId: 't1', createdBy: 'bob', expiresAt: Timestamp.fromMillis(Date.now() - 1000) });
      await setDoc(doc(ctx.firestore(), 'inviteCodes/T2CODE'), { treadmillId: 't2', createdBy: 'mallory', expiresAt: Timestamp.fromMillis(Date.now() + 3600e3) });
    });
    await assertFails(join('carol', 'OLD999'));
    await assertFails(join('carol', 'T2CODE'));
  });
  test('invites: members only, at most 7 days', async () => {
    const ok = Timestamp.fromMillis(Date.now() + 3600e3);
    await assertFails(setDoc(doc(db('carol'), 'inviteCodes/X1'), { treadmillId: 't1', createdBy: 'carol', expiresAt: ok }));
    await assertFails(setDoc(doc(db('bob'), 'inviteCodes/X2'), { treadmillId: 't1', createdBy: 'bob', expiresAt: Timestamp.fromMillis(Date.now() + 8 * 86400e3) }));
  });
});

describe('leave and owner edits', () => {
  test('member leaves', async () => {
    await assertSucceeds(updateDoc(doc(db('bob'), 'treadmills/t1'), { authorizedUserUids: arrayRemove('bob'), updatedAt: serverTimestamp() }));
  });
  test('member cannot remove others', async () => {
    await assertFails(updateDoc(doc(db('bob'), 'treadmills/t1'), { authorizedUserUids: arrayRemove('alice'), updatedAt: serverTimestamp() }));
  });
  test('owner edits intervals, member cannot', async () => {
    await assertSucceeds(updateDoc(doc(db('alice'), 'treadmills/t1'), { name: 'Giro salon', lubricationIntervalKm: 400, beltChangeIntervalKm: 3000, updatedAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(db('bob'), 'treadmills/t1'), { lubricationIntervalKm: 400 }));
  });
  test('owner cannot hand over ownership or drop themself', async () => {
    await assertFails(updateDoc(doc(db('alice'), 'treadmills/t1'), { ownerUid: 'bob' }));
    await assertFails(updateDoc(doc(db('alice'), 'treadmills/t1'), { authorizedUserUids: ['bob'] }));
  });
  test('only the owner deletes', async () => {
    await assertFails(deleteDoc(doc(db('bob'), 'treadmills/t1')));
    await assertSucceeds(deleteDoc(doc(db('alice'), 'treadmills/t1')));
  });
});

describe('private user data', () => {
  test('only the user reads and writes their documents', async () => {
    await assertSucceeds(getDoc(doc(db('bob'), 'users/bob/shoes/s1')));
    await assertFails(getDoc(doc(db('alice'), 'users/bob/shoes/s1')));
    await assertFails(setDoc(doc(db('alice'), 'users/bob/workouts/x'), { distanceKm: 1 }));
    await assertSucceeds(setDoc(doc(db('bob'), 'users/bob'), { displayName: 'Bob', maxHr: 185 }, { merge: true }));
  });
});
