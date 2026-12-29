const crypto = require('node:crypto');
const admin = require('firebase-admin');
const { tableOf, settle: settleTable } = require('./_poker');

const DEFAULT_DB = 'https://caldoris-parlor-default-rtdb.firebaseio.com';
const MIN_BET = 10;
const START_CHIPS = 1000;
const REFILL = 500;
const REFILL_WAIT_MS = 30 * 60 * 1000;
const RANKS = 'A23456789TJQK';
const SUITS = 'SHDC';

function init() {
  if (admin.apps.length) return;
  admin.initializeApp({
    credential: admin.credential.cert(JSON.parse(process.env.SERVICE_ACCOUNT_JSON)),
    databaseURL: process.env.DATABASE_URL || DEFAULT_DB,
  });
}

function total(h) {
  let s = 0;
  let aces = 0;
  for (let i = 0; i + 1 < h.length; i += 2) {
    const r = h[i];
    if (r === 'A') { aces++; s += 11; }
    else if ('TJQK'.includes(r)) s += 10;
    else s += Number(r);
  }
  while (s > 21 && aces > 0) { s -= 10; aces--; }
  return s;
}

function newShoe() {
  const cards = [];
  for (let d = 0; d < 6; d++) for (const r of RANKS) for (const su of SUITS) cards.push(r + su);
  for (let i = cards.length - 1; i > 0; i--) {
    const j = crypto.randomInt(i + 1);
    [cards[i], cards[j]] = [cards[j], cards[i]];
  }
  return cards.join('');
}

function draw(s) {
  const c = s.shoe.slice(-2);
  s.shoe = s.shoe.slice(0, -2);
  return c;
}

function normalize(cur) {
  const s = cur && typeof cur === 'object' ? cur : {};
  return {
    chips: Number.isInteger(s.chips) ? s.chips : START_CHIPS,
    peak: Number.isInteger(s.peak) ? s.peak : START_CHIPS,
    wins: s.wins | 0,
    losses: s.losses | 0,
    pushes: s.pushes | 0,
    phase: s.phase === 'play' ? 'play' : 'idle',
    shoe: typeof s.shoe === 'string' ? s.shoe : '',
    player: typeof s.player === 'string' ? s.player : '',
    dealer: typeof s.dealer === 'string' ? s.dealer : '',
    bet: s.bet | 0,
    lastBet: s.lastBet | 0,
    doubled: s.doubled === true,
    brokeAt: Number.isFinite(s.brokeAt) ? s.brokeAt : 0,
  };
}

function settle(s, out) {
  const pBj = s.player.length === 4 && total(s.player) === 21;
  const dBj = s.dealer.length === 4 && total(s.dealer) === 21;
  const pt = total(s.player);
  if (pt <= 21 && !pBj && !dBj) {
    while (total(s.dealer) < 17) s.dealer += draw(s);
  }
  const dt = total(s.dealer);
  let payout;
  let text;
  if (pBj && dBj) { payout = s.bet; text = 'Both have blackjack - push'; }
  else if (pBj) { payout = s.bet + Math.floor(s.bet * 3 / 2); text = 'Blackjack!'; }
  else if (dBj) { payout = 0; text = 'Dealer has blackjack'; }
  else if (pt > 21) { payout = 0; text = 'Bust'; }
  else if (dt > 21) { payout = s.bet * 2; text = 'Dealer busts'; }
  else if (pt > dt) { payout = s.bet * 2; text = 'You win'; }
  else if (pt === dt) { payout = s.bet; text = 'Push'; }
  else { payout = 0; text = 'Dealer wins'; }
  const delta = payout - s.bet;
  s.chips += payout;
  s.peak = Math.max(s.peak, s.chips);
  if (delta > 0) s.wins++;
  else if (delta < 0) s.losses++;
  else s.pushes++;
  s.phase = 'idle';
  if (s.chips < MIN_BET && !out.atTable) s.brokeAt = Date.now();
  out.result = { text, delta, kind: delta > 0 ? 'win' : delta < 0 ? 'lose' : 'push' };
}

function apply(cur, action, bet, out) {
  out.error = null;
  out.result = null;
  out.refilled = false;
  const s = normalize(cur);
  if (s.phase === 'idle' && s.chips < MIN_BET && !out.atTable) {
    const now = Date.now();
    if (!s.brokeAt) s.brokeAt = now;
    if (now - s.brokeAt >= REFILL_WAIT_MS) {
      s.chips = REFILL;
      s.brokeAt = 0;
      out.refilled = true;
    }
  } else if (s.chips >= MIN_BET || out.atTable) {
    s.brokeAt = 0;
  }
  if (action === 'deal') {
    if (s.phase === 'play') {
      out.error = 'A hand is already in progress.';
    } else if (!Number.isInteger(bet) || bet < MIN_BET || bet > s.chips) {
      out.error = 'That bet is not allowed.';
    } else {
      if (s.shoe.length < 40) s.shoe = newShoe();
      s.chips -= bet;
      s.bet = bet;
      s.lastBet = bet;
      s.doubled = false;
      const p1 = draw(s);
      const d1 = draw(s);
      const p2 = draw(s);
      const d2 = draw(s);
      s.player = p1 + p2;
      s.dealer = d1 + d2;
      s.phase = 'play';
      if (total(s.player) === 21 || total(s.dealer) === 21) settle(s, out);
    }
  } else if (action === 'hit' || action === 'stand' || action === 'double') {
    if (s.phase !== 'play') {
      out.error = 'There is no hand in progress.';
    } else if (action === 'hit') {
      s.player += draw(s);
      const t = total(s.player);
      if (t >= 21) settle(s, out);
    } else if (action === 'stand') {
      settle(s, out);
    } else if (s.player.length !== 4 || s.chips < s.bet) {
      out.error = 'You can only double on your first two cards with enough chips.';
    } else {
      s.chips -= s.bet;
      s.bet *= 2;
      s.doubled = true;
      s.player += draw(s);
      settle(s, out);
    }
  }
  return s;
}

function view(s, out) {
  const playing = s.phase === 'play';
  return {
    chips: s.chips,
    peak: s.peak,
    wins: s.wins,
    losses: s.losses,
    pushes: s.pushes,
    phase: s.phase,
    player: s.player,
    dealer: playing ? s.dealer.slice(0, 2) + '??' : s.dealer,
    bet: s.bet,
    lastBet: s.lastBet,
    doubled: s.doubled,
    result: out.result,
    refilled: out.refilled,
    atTable: out.atTable || 0,
    refillIn: s.phase === 'idle' && s.chips < MIN_BET && s.brokeAt && !out.atTable ? Math.max(0, s.brokeAt + REFILL_WAIT_MS - Date.now()) : 0,
  };
}

module.exports = async function handler(req, res) {
  if (req.method !== 'POST') return res.status(405).json({ error: 'Use POST.' });
  if (!process.env.SERVICE_ACCOUNT_JSON) return res.status(500).json({ error: 'No SERVICE_ACCOUNT_JSON set on this service.' });
  let body = req.body;
  if (typeof body === 'string') {
    try { body = JSON.parse(body); } catch { body = null; }
  }
  const action = body && body.action;
  const bet = body && body.bet;
  if (!['state', 'deal', 'hit', 'stand', 'double'].includes(action)) return res.status(400).json({ error: 'Unknown action.' });
  const header = req.headers.authorization || '';
  if (!header.startsWith('Bearer ')) return res.status(401).json({ error: 'Not signed in.' });
  try {
    init();
    const decoded = await admin.auth().verifyIdToken(header.slice(7));
    if (!/^[0-9a-f-]{36}$/.test(decoded.uid)) return res.status(401).json({ error: 'Not a Minecraft account.' });
    if (action === 'state') await settleTable(decoded.uid, false);
    const at = await tableOf(decoded.uid);
    const out = { atTable: at ? at.amount : 0 };
    const ref = admin.database().ref('parlor-bank/' + decoded.uid);
    const result = await ref.transaction((cur) => apply(cur, action, bet, out));
    if (!result.committed) return res.status(409).json({ error: 'The bank was busy, try again.' });
    if (out.error) {
      return res.status(400).json({ error: out.error, state: view(normalize(result.snapshot.val()), { result: null, refilled: false, atTable: out.atTable }) });
    }
    return res.status(200).json(view(normalize(result.snapshot.val()), out));
  } catch (e) {
    return res.status(500).json({ error: 'Bank error: ' + e.message });
  }
};
