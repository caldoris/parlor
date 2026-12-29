const crypto = require('node:crypto');

const MAX = 8;
const SB = 10;
const BB = 20;
const RANKS = 'A23456789TJQK';
const SUITS = 'SHDC';
const START_STACK = 500;

function fail(msg, status = 400) {
  const e = new Error(msg);
  e.status = status;
  throw e;
}

function shuffle(a) {
  for (let i = a.length - 1; i > 0; i--) {
    const j = crypto.randomInt(i + 1);
    [a[i], a[j]] = [a[j], a[i]];
  }
  return a;
}


const val = (r) => (r === 'A' ? 14 : r === 'K' ? 13 : r === 'Q' ? 12 : r === 'J' ? 11 : r === 'T' ? 10 : Number(r));

function score5(c) {
  const r = c.map((x) => val(x[0]));
  const flush = c.every((x) => x[1] === c[0][1]);
  const cnt = new Array(15).fill(0);
  for (const x of r) cnt[x]++;
  const groups = [];
  for (let x = 14; x >= 2; x--) if (cnt[x] > 0) groups.push([cnt[x], x]);
  groups.sort((a, b) => (a[0] !== b[0] ? b[0] - a[0] : b[1] - a[1]));
  let high = 0;
  let straight = false;
  if (groups.length === 5) {
    const max = groups[0][1];
    const min = groups[4][1];
    if (max - min === 4) { straight = true; high = max; }
    else if (max === 14 && groups[1][1] === 5 && min === 2) { straight = true; high = 5; }
  }
  let cat;
  if (straight && flush) cat = 8;
  else if (groups[0][0] === 4) cat = 7;
  else if (groups[0][0] === 3 && groups[1][0] === 2) cat = 6;
  else if (flush) cat = 5;
  else if (straight) cat = 4;
  else if (groups[0][0] === 3) cat = 3;
  else if (groups[0][0] === 2 && groups[1][0] === 2) cat = 2;
  else if (groups[0][0] === 2) cat = 1;
  else cat = 0;
  let tb = 0;
  if (straight) tb = high;
  else for (const g of groups) tb = tb * 15 + g[1];
  return cat * 2 ** 40 + tb;
}

function bestScore(cards) {
  const n = cards.length / 2;
  if (n < 5) return -1;
  const c = [];
  for (let i = 0; i < n; i++) c.push(cards.slice(2 * i, 2 * i + 2));
  let best = -1;
  for (let mask = 0; mask < (1 << n); mask++) {
    let bits = 0;
    for (let m = mask; m; m &= m - 1) bits++;
    if (bits !== 5) continue;
    const pick = [];
    for (let i = 0; i < n; i++) if ((mask >> i) & 1) pick.push(c[i]);
    best = Math.max(best, score5(pick));
  }
  return best;
}

function handName(score) {
  const cat = Math.floor(score / 2 ** 40);
  const tb = score % 2 ** 40;
  switch (cat) {
    case 8: return tb === 14 ? 'Royal flush' : 'Straight flush';
    case 7: return 'Four of a kind';
    case 6: return 'Full house';
    case 5: return 'Flush';
    case 4: return 'Straight';
    case 3: return 'Three of a kind';
    case 2: return 'Two pair';
    case 1: return 'Pair';
    default: return 'High card';
  }
}


const seatsIn = (ctx) => { const o = []; for (let k = 0; k < MAX; k++) if (ctx.seats[k]) o.push(k); return o; };
const seatOf = (ctx) => { for (let k = 0; k < MAX; k++) if (ctx.seats[k] === ctx.uid) return k; return -1; };
function hostSeat(ctx) {
  let best = -1;
  for (const k of seatsIn(ctx)) if (best < 0 || (ctx.joined[k] || 0) < (ctx.joined[best] || 0)) best = k;
  return best;
}

const inGame = (s, k) => s.ord.indexOf(String(k)) >= 0;
function ordNext(s, k) {
  const i = s.ord.indexOf(String(k));
  if (i < 0 || !s.ord.length) return -1;
  return Number(s.ord[(i + 1) % s.ord.length]);
}
function ordPrev(s, k) {
  const i = s.ord.indexOf(String(k));
  if (i < 0 || !s.ord.length) return -1;
  return Number(s.ord[(i - 1 + s.ord.length) % s.ord.length]);
}
const live = (s, k) => s.st[k] === 'a' || s.st[k] === 'A';
const pot = (s) => s.tot.reduce((a, b) => a + b, 0);
const playersWithChips = (s) => [...s.ord].filter((c) => s.stacks[Number(c)] > 0).length;
const callAmount = (s, k) => Math.max(0, s.curBet - s.bets[k]);
const maxRaiseTo = (s, k) => s.bets[k] + s.stacks[k];
const minRaiseTo = (s, k) => Math.min(s.curBet === 0 ? BB : s.curBet + s.minRaise, maxRaiseTo(s, k));

function payChips(s, k, amount) {
  amount = Math.max(0, Math.min(amount, s.stacks[k]));
  s.stacks[k] -= amount;
  s.bets[k] += amount;
  s.tot[k] += amount;
  if (s.stacks[k] === 0 && s.st[k] === 'a') s.st[k] = 'A';
}

function drawCards(s, n) {
  let out = '';
  for (let i = 0; i < n && s.deck.length >= 2; i++) {
    out += s.deck.slice(-2);
    s.deck = s.deck.slice(0, -2);
  }
  return out;
}

function nextToAct(s, from) {
  let seat = from;
  for (let i = 0; i < s.ord.length; i++) {
    seat = ordNext(s, seat);
    if (seat < 0) return -1;
    if (s.st[seat] === 'a' && (!s.acted[seat] || s.bets[seat] !== s.curBet)) return seat;
  }
  return -1;
}

function advance(s, from) {
  for (;;) {
    let liveCount = 0;
    let able = 0;
    for (const c of s.ord) {
      const k = Number(c);
      if (s.st[k] === 'a') { able++; liveCount++; }
      else if (s.st[k] === 'A') liveCount++;
    }
    if (liveCount <= 1) { awardUncontested(s); return; }
    const solo = able <= 1;
    let done = true;
    for (const c of s.ord) {
      const k = Number(c);
      if (s.st[k] === 'a' && (s.bets[k] !== s.curBet || (!solo && !s.acted[k]))) done = false;
    }
    if (!done) {
      s.turn = nextToAct(s, from);
      if (s.turn < 0) s.turn = ordNext(s, from);
      return;
    }
    if (s.stage >= 3) { showdown(s); return; }
    s.stage++;
    s.board += drawCards(s, s.stage === 1 ? 3 : 1);
    for (let k = 0; k < MAX; k++) { s.bets[k] = 0; s.acted[k] = false; }
    s.curBet = 0;
    s.minRaise = BB;
    from = s.dealer;
    s.turn = -1;
  }
}

function awardUncontested(s) {
  let winnerSeat = -1;
  for (const c of s.ord) if (live(s, Number(c))) winnerSeat = Number(c);
  const pay = new Array(MAX).fill(0);
  if (winnerSeat >= 0) pay[winnerSeat] = pot(s);
  else if (s.ord.length) pay[Number(s.ord[0])] = pot(s);
  s.showdown = false;
  finishHand(s, pay, new Array(MAX).fill(''));
}

function showdown(s) {
  s.showdown = true;
  const sc = new Array(MAX).fill(0);
  for (let k = 0; k < MAX; k++) if (live(s, k) && (s.hands[k] || '').length === 4) sc[k] = bestScore(s.hands[k] + s.board);
  const c = s.tot.slice();
  const pay = new Array(MAX).fill(0);
  const nm = new Array(MAX).fill('');
  for (;;) {
    let level = Infinity;
    for (let k = 0; k < MAX; k++) if (live(s, k) && c[k] > 0) level = Math.min(level, c[k]);
    if (level === Infinity) break;
    const elig = [];
    for (let k = 0; k < MAX; k++) if (live(s, k) && c[k] > 0) elig.push(k);
    let p = 0;
    for (let k = 0; k < MAX; k++) { const take = Math.min(c[k], level); p += take; c[k] -= take; }
    let best = -Infinity;
    for (const k of elig) best = Math.max(best, sc[k]);
    const winners = elig.filter((k) => sc[k] === best);
    let ordered = [];
    let t = s.dealer;
    for (let i = 0; i < s.ord.length; i++) { t = ordNext(s, t); if (winners.includes(t)) ordered.push(t); }
    if (!ordered.length) ordered = winners;
    const share = Math.floor(p / ordered.length);
    const rem = p - share * ordered.length;
    ordered.forEach((w, i) => { pay[w] += share + (i < rem ? 1 : 0); nm[w] = handName(sc[w]); });
  }
  let leftover = 0;
  for (let k = 0; k < MAX; k++) leftover += c[k];
  if (leftover > 0) {
    let bestSeat = -1;
    for (let k = 0; k < MAX; k++) if (live(s, k) && (bestSeat < 0 || sc[k] > sc[bestSeat])) bestSeat = k;
    if (bestSeat >= 0) pay[bestSeat] += leftover;
  }
  finishHand(s, pay, nm);
}

function finishHand(s, pay, nm) {
  const parts = [];
  for (let k = 0; k < MAX; k++) {
    if (pay[k] <= 0) continue;
    s.stacks[k] += pay[k];
    parts.push(k + ':' + pay[k] + ':' + (nm[k] || ''));
  }
  s.winText = parts.join('|');
  s.stage = 4;
  s.turn = -1;
  s.curBet = 0;
  for (let k = 0; k < MAX; k++) { s.bets[k] = 0; s.tot[k] = 0; }
  if (playersWithChips(s) <= 1) {
    let w = -1;
    for (const c of s.ord) if (w < 0 || s.stacks[Number(c)] > s.stacks[w]) w = Number(c);
    s.winner = w;
  }
}

function dealHand(s) {
  s.v += 1;
  s.handNo += 1;
  const part = [];
  for (const c of s.ord) if (s.stacks[Number(c)] > 0) part.push(Number(c));
  if (part.length < 2) { s.stage = 4; s.turn = -1; return; }
  let d = s.dealer;
  for (let i = 0; i < s.ord.length; i++) {
    d = d < 0 ? Number(s.ord[0]) : ordNext(s, d);
    if (part.includes(d)) break;
  }
  s.dealer = d;
  const cards = [];
  for (const r of RANKS) for (const su of SUITS) cards.push(r + su);
  shuffle(cards);
  s.deck = cards.join('');
  s.board = '';
  s.showdown = false;
  s.winText = '';
  s.stage = 0;
  s.curBet = 0;
  s.minRaise = BB;
  for (let k = 0; k < MAX; k++) {
    s.bets[k] = 0; s.tot[k] = 0; s.acted[k] = false; s.hands[k] = '';
    s.st[k] = part.includes(k) ? 'a' : 'o';
  }
  for (let r = 0; r < 2; r++) for (const k of part) s.hands[k] += drawCards(s, 1);
  let sb;
  let bb;
  if (part.length === 2) {
    sb = s.dealer;
    bb = part[0] === s.dealer ? part[1] : part[0];
  } else {
    sb = s.dealer;
    do { sb = ordNext(s, sb); } while (!part.includes(sb));
    bb = sb;
    do { bb = ordNext(s, bb); } while (!part.includes(bb));
  }
  payChips(s, sb, SB);
  payChips(s, bb, BB);
  s.curBet = 0;
  for (let k = 0; k < MAX; k++) s.curBet = Math.max(s.curBet, s.bets[k]);
  s.turn = -1;
  advance(s, bb);
}

function blank(prev) {
  return {
    game: 'poker', started: true, v: (prev ? prev.v : 0) + 1, round: 1, ord: '', deck: '', board: '',
    stacks: new Array(MAX).fill(0), bets: new Array(MAX).fill(0), tot: new Array(MAX).fill(0),
    st: new Array(MAX).fill('o'), acted: new Array(MAX).fill(false), dealer: -1, turn: -1, stage: 4, curBet: 0,
    minRaise: BB, handNo: 0, showdown: false, winText: '', winner: -1, moves: 0, hands: {}, uids: {},
  };
}

function normalize(cur) {
  const s = JSON.parse(JSON.stringify(cur));
  const arr = (a, fill) => { const o = []; for (let k = 0; k < MAX; k++) o.push(a && a[k] !== undefined && a[k] !== null ? a[k] : fill); return o; };
  s.stacks = arr(s.stacks, 0); s.bets = arr(s.bets, 0); s.tot = arr(s.tot, 0); s.st = arr(s.st, 'o'); s.acted = arr(s.acted, false);
  const objOf = (o) => { const r = {}; for (let k = 0; k < MAX; k++) if (o && o[k]) r[k] = o[k]; return r; };
  s.hands = objOf(s.hands); s.uids = objOf(s.uids);
  s.ord = s.ord || ''; s.deck = s.deck || ''; s.board = s.board || ''; s.winText = s.winText || '';
  return s;
}

function toLobby(s, clearSeat, owed) {
  const roomPatch = { started: false, er: 0 };
  for (let k = 0; k < MAX; k++) roomPatch['r' + k] = false;
  if (clearSeat >= 0) { roomPatch['n' + clearSeat] = ''; roomPatch['u' + clearSeat] = ''; }
  for (const u of Object.keys(owed || {})) roomPatch['lf_' + u] = owed[u];
  const t = blank(s);
  t.started = false;
  t.round = s.round;
  return { state: t, roomPatch };
}

function startMatch(prev, ctx, fresh) {
  const s = blank(prev);
  s.round = fresh ? 1 : (prev ? prev.round : 0) + 1;
  const players = seatsIn(ctx).filter((k) => ctx.escrow[ctx.seats[k]]);
  if (players.length < 2) fail('Everybody needs a buy-in to play (at least 2 players).');
  s.ord = players.join('');
  for (const k of players) { s.stacks[k] = START_STACK; s.uids[k] = ctx.seats[k]; }
  dealHand(s);
  const roomPatch = { started: true, er: 0, ea: 0 };
  for (let k = 0; k < MAX; k++) roomPatch['r' + k] = false;
  return { state: s, roomPatch };
}

function apply(cur, body, ctx) {
  const me = seatOf(ctx);
  if (me < 0) fail('You are not in this game.', 403);
  const s = cur && typeof cur === 'object' ? normalize(cur) : null;
  const running = !!s && s.started === true;
  const action = body.action;

  if (action === 'start') {
    if (running) fail('The game has already started.');
    if (hostSeat(ctx) !== me) fail('Only the host can start the game.', 403);
    return startMatch(s, ctx, true);
  }
  if (!running) fail('The game is not running.');

  if (action === 'next') {
    if (s.winner < 0) fail('The match is not over.');
    if (hostSeat(ctx) !== me) fail('Only the host can do that.', 403);
    for (const k of seatsIn(ctx)) if (!ctx.ready[k]) fail('Not everybody is ready.');
    return startMatch(s, ctx, false);
  }

  if (action === 'lobby') {
    if (hostSeat(ctx) !== me) fail('Only the host can do that.', 403);
    const owed = {};
    if (s.ord.length === 1) {
      const last = Number(s.ord[0]);
      if (s.uids[last]) owed[s.uids[last]] = s.stacks[last] + (s.stage < 4 ? pot(s) : 0);
    }
    return toLobby(s, -1, owed);
  }

  if (action === 'nexthand') {
    if (hostSeat(ctx) !== me) fail('Only the host can do that.', 403);
    if (s.stage !== 4 || s.winner >= 0 || s.handNo <= 0) fail('The hand is not over.');
    if (playersWithChips(s) <= 1) fail('The match is over.');
    dealHand(s);
    return { state: s, roomPatch: {} };
  }

  if (action === 'finish') {
    if (hostSeat(ctx) !== me) fail('Only the host can do that.', 403);
    if (s.stage !== 4 || s.winner >= 0 || playersWithChips(s) > 1) fail('Nothing to finish.');
    finishHand(s, new Array(MAX).fill(0), new Array(MAX).fill(''));
    s.v += 1;
    return { state: s, roomPatch: {} };
  }

  if (action === 'remove') {
    const seat = Number(body.seat);
    if (!Number.isInteger(seat) || seat < 0 || seat >= MAX) fail('Bad seat.');
    const idx = s.ord.indexOf(String(seat));
    if (idx < 0) fail('That player is not in the game.');
    const gone = !ctx.seats[seat];
    const voted = ctx.room.er && ctx.room.erT === seat && ctx.room.ea !== ctx.room.er && s.turn === seat && s.winner < 0;
    if (!(seat === me || gone || voted)) fail('You cannot remove that player.', 403);
    const wasTurn = s.turn === seat;
    const prev = ordPrev(s, seat);
    if (s.stage < 4 && live(s, seat)) s.st[seat] = 'f';
    const owed = {};
    const uid = s.uids[seat];
    if (uid) owed[uid] = s.stacks[seat];
    s.stacks[seat] = 0;
    if (s.dealer === seat) s.dealer = prev;
    s.ord = s.ord.slice(0, idx) + s.ord.slice(idx + 1);
    delete s.hands[seat];
    if (s.ord.length <= 1) {
      if (s.ord.length === 1) {
        const last = Number(s.ord[0]);
        if (s.uids[last]) owed[s.uids[last]] = s.stacks[last] + (s.stage < 4 ? pot(s) : 0);
      }
      return toLobby(s, seat, owed);
    }
    s.moves += 1;
    s.v += 1;
    if (s.stage < 4) {
      if (wasTurn) advance(s, prev);
      else if (s.turn >= 0 && inGame(s, s.turn)) advance(s, ordPrev(s, s.turn));
      else advance(s, prev);
    } else if (s.winner < 0 && playersWithChips(s) <= 1) {
      finishHand(s, new Array(MAX).fill(0), new Array(MAX).fill(''));
    }
    const roomPatch = { er: 0 };
    roomPatch['n' + seat] = '';
    roomPatch['u' + seat] = '';
    for (const u of Object.keys(owed)) roomPatch['lf_' + u] = owed[u];
    return { state: s, roomPatch };
  }

  if (action === 'act') {
    if (s.winner >= 0 || s.stage >= 4) fail('There is no hand in play.');
    if (!(s.turn === me && inGame(s, me) && s.st[me] === 'a')) fail('It is not your turn.');
    const kind = String(body.kind);
    if (kind === 'F') {
      s.st[me] = 'f';
    } else if (kind === 'C') {
      payChips(s, me, callAmount(s, me));
    } else if (kind === 'R') {
      const to = Number(body.to);
      if (!Number.isFinite(to)) fail('Bad amount.');
      const target = Math.max(Math.min(Math.floor(to), maxRaiseTo(s, me)), minRaiseTo(s, me));
      if (target <= s.curBet) {
        payChips(s, me, callAmount(s, me));
      } else {
        const size = target - s.curBet;
        payChips(s, me, target - s.bets[me]);
        if (size >= s.minRaise) s.minRaise = size;
        s.curBet = target;
        for (let k = 0; k < MAX; k++) if (k !== me && s.st[k] === 'a') s.acted[k] = false;
      }
    } else fail('Unknown move.');
    s.acted[me] = true;
    s.moves += 1;
    s.v += 1;
    advance(s, me);
    return { state: s, roomPatch: {} };
  }
  fail('Unknown action.');
}

function publicView(s) {
  const o = {
    game: 'poker', started: s.started === true, v: s.v, round: s.round, ord: s.ord, bd: s.board, dl: s.dealer,
    turn: s.turn, stg: s.stage, cb: s.curBet, mr: s.minRaise, hn: s.handNo, sd: s.showdown === true,
    win: s.winText, winner: s.winner, mv: s.moves, st: s.st.join(''), ac: s.acted.map((a) => (a ? '1' : '0')).join(''),
  };
  for (let k = 0; k < MAX; k++) {
    o['s' + k] = s.stacks[k]; o['b' + k] = s.bets[k]; o['t' + k] = s.tot[k];
    o['h' + k] = s.showdown && s.stage === 4 && live(s, k) && (s.hands[k] || '').length === 4 ? s.hands[k] : '';
  }
  return o;
}

function privateViews(s) {
  const out = {};
  for (const k of Object.keys(s.uids || {})) if (s.uids[k]) out[s.uids[k]] = { v: s.v, h: (s.hands && s.hands[k]) || '' };
  return out;
}

module.exports = { apply, publicView, privateViews, needsEscrow: true, START_STACK };
