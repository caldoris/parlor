const admin = require('firebase-admin');
const { BUYIN, tableOf, settle, buyIn, chipsOf } = require('./_poker');

const DEFAULT_DB = 'https://caldoris-parlor-default-rtdb.firebaseio.com';

function init() {
  if (admin.apps.length) return;
  admin.initializeApp({
    credential: admin.credential.cert(JSON.parse(process.env.SERVICE_ACCOUNT_JSON)),
    databaseURL: process.env.DATABASE_URL || DEFAULT_DB,
  });
}

module.exports = async function handler(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Use POST.' });
  if (!process.env.SERVICE_ACCOUNT_JSON) return res.status(500).json({ error: 'No SERVICE_ACCOUNT_JSON set on this service.' });
  let body = req.body;
  if (typeof body === 'string') {
    try { body = JSON.parse(body); } catch { body = null; }
  }
  const action = body && body.action;
  const code = body && body.code;
  if (!['buyin', 'cashout'].includes(action)) return res.status(400).json({ error: 'Unknown action.' });
  if (action === 'buyin' && !(typeof code === 'string' && /^[A-Z0-9]{3,8}$/.test(code))) return res.status(400).json({ error: 'Bad room code.' });
  const header = req.headers.authorization || '';
  if (!header.startsWith('Bearer ')) return res.status(401).json({ error: 'Not signed in.' });
  try {
    init();
    const decoded = await admin.auth().verifyIdToken(header.slice(7));
    if (!/^[0-9a-f-]{36}$/.test(decoded.uid)) return res.status(401).json({ error: 'Not a Minecraft account.' });
    let paid = 0;
    if (action === 'buyin') {
      await buyIn(decoded.uid, code);
    } else {
      paid = (await settle(decoded.uid, true)).paid;
    }
    const at = await tableOf(decoded.uid);
    return res.status(200).json({ chips: await chipsOf(decoded.uid), paid, buyin: BUYIN, atTable: at ? at.amount : 0 });
  } catch (e) {
    return res.status(e.status || 500).json({ error: e.status ? e.message : 'Bank error: ' + e.message });
  }
};
