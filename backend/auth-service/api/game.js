const admin = require('firebase-admin');
const engines = {
  crazyeights: require('./_ce'),
};
try { engines.battleship = require('./_bs'); } catch (e) { if (e.code !== 'MODULE_NOT_FOUND') throw e; }
try { engines.poker = require('./_pk'); } catch (e) { if (e.code !== 'MODULE_NOT_FOUND') throw e; }

const DEFAULT_DB = 'https://caldoris-parlor-default-rtdb.firebaseio.com';
const MAX = 8;

function init() {
  if (admin.apps.length) return;
  admin.initializeApp({
    credential: admin.credential.cert(JSON.parse(process.env.SERVICE_ACCOUNT_JSON)),
    databaseURL: process.env.DATABASE_URL || DEFAULT_DB,
  });
}

function db() { return admin.database(); }

function ctxOf(room, uid) {
  const seats = {};
  const joined = {};
  const ready = {};
  for (let k = 0; k < MAX; k++) {
    const u = room['u' + k];
    if (typeof u === 'string' && u) seats[k] = u;
    joined[k] = Number(room['jo' + k]) || 0;
    ready[k] = room['r' + k] === true;
  }
  if (room.hostUuid && !seats[0] && room.game === 'battleship') seats[0] = room.hostUuid;
  if (room.guestUuid && !seats[1] && room.game === 'battleship') seats[1] = room.guestUuid;
  return { uid, seats, joined, ready, room };
}

async function putNewer(ref, value) {
  await ref.transaction((cur) => {
    if (cur === null || cur === undefined) return value;
    if (typeof cur === 'object' && Number.isFinite(cur.v) && cur.v >= value.v) return undefined;
    return value;
  });
}

async function publish(engine, code, state, roomPatch) {
  const priv = engine.privateViews(state);
  for (const uid of Object.keys(priv)) await putNewer(db().ref('parlor-priv/' + code + '/' + uid), priv[uid]);
  await putNewer(db().ref('parlor-games/' + code), engine.publicView(state));
  if (roomPatch && Object.keys(roomPatch).length) {
    const roomOnly = {};
    for (const k of Object.keys(roomPatch)) {
      if (k.startsWith('lf_')) await db().ref('parlor-owed/' + code + '/' + k.slice(3)).set(roomPatch[k]);
      else roomOnly[k] = roomPatch[k];
    }
    if (Object.keys(roomOnly).length) await db().ref('parlor-rooms/' + code).update(roomOnly);
  }
}

module.exports = async function handler(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Use POST.' });
  if (!process.env.SERVICE_ACCOUNT_JSON) return res.status(500).json({ error: 'No SERVICE_ACCOUNT_JSON set on this service.' });
  let body = req.body;
  if (typeof body === 'string') {
    try { body = JSON.parse(body); } catch { body = null; }
  }
  if (!body || typeof body !== 'object') return res.status(400).json({ error: 'Bad request.' });
  const engine = engines[body.game];
  if (!engine) return res.status(400).json({ error: 'Unknown game.' });
  if (typeof body.action !== 'string' || !/^[a-z]{2,12}$/.test(body.action)) return res.status(400).json({ error: 'Unknown action.' });
  if (!(typeof body.code === 'string' && /^[A-Z0-9]{3,8}$/.test(body.code))) return res.status(400).json({ error: 'Bad room code.' });
  const header = req.headers.authorization || '';
  if (!header.startsWith('Bearer ')) return res.status(401).json({ error: 'Not signed in.' });
  try {
    init();
    const decoded = await admin.auth().verifyIdToken(header.slice(7));
    if (!/^[0-9a-f-]{36}$/.test(decoded.uid)) return res.status(401).json({ error: 'Not a Minecraft account.' });
    const code = body.code;
    for (let attempt = 0; attempt < 6; attempt++) {
      const room = (await db().ref('parlor-rooms/' + code).once('value')).val();
      if (!room || room.game !== body.game) return res.status(404).json({ error: 'No such game.' });
      const ctx = ctxOf(room, decoded.uid);
      if (engine.needsEscrow) {
        ctx.escrow = {};
        for (const k of Object.keys(ctx.seats)) {
          const t = (await db().ref('parlor-bank-table/' + ctx.seats[k]).once('value')).val();
          if (t && t.code === code) ctx.escrow[ctx.seats[k]] = true;
        }
      }
      const secretRef = db().ref('parlor-secret/' + code);
      const cur = (await secretRef.once('value')).val();
      const oldV = cur && Number.isFinite(cur.v) ? cur.v : 0;
      const out = engine.apply(cur, body, ctx);
      const tx = await secretRef.transaction((now) => {
        if (now === null || now === undefined) return oldV === 0 ? out.state : out.state;
        return Number.isFinite(now.v) && now.v === oldV ? out.state : undefined;
      });
      if (!tx.committed) continue;
      await publish(engine, code, out.state, out.roomPatch);
      return res.status(200).json({ ok: true, v: out.state.v, extra: out.extra || null });
    }
    return res.status(409).json({ error: 'The table is busy, try again.' });
  } catch (e) {
    return res.status(e.status || 500).json({ error: e.status ? e.message : 'Game service error: ' + e.message });
  }
};
