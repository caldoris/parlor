const admin = require('firebase-admin');

const BUYIN = 500;
const START_CHIPS = 1000;

function db() { return admin.database(); }

async function tableOf(uid) {
  const v = (await db().ref('parlor-bank-table/' + uid).once('value')).val();
  return v && typeof v.code === 'string' && Number.isInteger(v.amount) ? v : null;
}

async function bankAdd(uid, n) {
  await db().ref('parlor-bank/' + uid).transaction((cur) => {
    const s = cur && typeof cur === 'object' ? cur : {};
    const chips = (Number.isInteger(s.chips) ? s.chips : START_CHIPS) + n;
    return { ...s, chips, peak: Math.max(Number.isInteger(s.peak) ? s.peak : START_CHIPS, chips) };
  });
}

async function settle(uid, force) {
  const cur = await tableOf(uid);
  if (!cur) return { paid: 0, settled: false };
  const roomRef = db().ref('parlor-rooms/' + cur.code);
  const room = (await roomRef.once('value')).val();
  let seat = -1;
  if (room) for (let k = 0; k < 8; k++) if (room['u' + k] === uid) seat = k;
  const lf = room ? (await db().ref('parlor-owed/' + cur.code + '/' + uid).once('value')).val() ?? undefined : undefined;
  const state = room ? (await db().ref('parlor-secret/' + cur.code).once('value')).val() : null;
  const matchOn = !!state && state.started === true;
  const running = matchOn && seat >= 0 && !Number.isInteger(lf);
  if (running && !force) return { paid: 0, settled: false, busy: true };

  let claimed = null;
  const tx = await db().ref('parlor-bank-table/' + uid).transaction((c) => {
    if (!c || c.code !== cur.code) return undefined;
    claimed = c;
    return null;
  });
  if (!tx.committed || !claimed) return { paid: 0, settled: false };

  let value;
  if (room && Number.isInteger(lf)) value = lf;
  else if (room && matchOn && seat >= 0) {
    const stack = state && state.stacks ? state.stacks[seat] : 0;
    value = state && state.uids && state.uids[seat] === uid && Number.isInteger(stack) ? stack : 0;
  }
  else if (room && !matchOn) value = claimed.amount;
  else if (room) value = 0;
  else value = claimed.amount;
  value = Math.max(0, Math.floor(value));

  let pay = 0;
  await db().ref('parlor-bank-poker/' + cur.code).transaction((p) => {
    const pool = Number.isInteger(p) ? p : 0;
    pay = Math.min(value, pool);
    const left = pool - pay;
    return left > 0 ? left : null;
  });
  if (pay > 0) await bankAdd(uid, pay);
  if (room && lf !== undefined) await db().ref('parlor-owed/' + cur.code + '/' + uid).remove();
  return { paid: pay, settled: true };
}

async function buyIn(uid, code) {
  await settle(uid, true);
  const tRef = db().ref('parlor-bank-table/' + uid);
  const t = await tRef.transaction((c) => (c ? undefined : { code, amount: BUYIN }));
  if (!t.committed) throw new Error('You are already sitting at a table.');
  let have = 0;
  let ok = false;
  const b = await db().ref('parlor-bank/' + uid).transaction((cur) => {
    ok = false;
    const s = cur && typeof cur === 'object' ? cur : {};
    have = Number.isInteger(s.chips) ? s.chips : START_CHIPS;
    if (have < BUYIN) return undefined;
    ok = true;
    return { ...s, chips: have - BUYIN };
  });
  if (!b.committed || !ok) {
    await tRef.remove();
    const err = new Error('You need ' + BUYIN + ' chips to sit at a poker table (you have ' + have + ').');
    err.status = 400;
    throw err;
  }
  await db().ref('parlor-bank-poker/' + code).transaction((p) => (Number.isInteger(p) ? p : 0) + BUYIN);
  await db().ref('parlor-owed/' + code + '/' + uid).remove();
  return have - BUYIN;
}

async function chipsOf(uid) {
  const v = (await db().ref('parlor-bank/' + uid + '/chips').once('value')).val();
  return Number.isInteger(v) ? v : START_CHIPS;
}

module.exports = { BUYIN, tableOf, settle, buyIn, chipsOf };
