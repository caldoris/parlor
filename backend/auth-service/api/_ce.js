const crypto = require('node:crypto');

const RANKS = 'A23456789TJQK';
const SUITS = 'SHDC';
const MAX = 8;
const FORFEIT_MIN_MOVES = 4;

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

function seated(ctx) {
  const out = [];
  for (let k = 0; k < MAX; k++) if (ctx.seats[k]) out.push(k);
  return out;
}

function hostSeat(ctx) {
  let best = -1;
  for (const k of seated(ctx)) if (best < 0 || (ctx.joined[k] || 0) < (ctx.joined[best] || 0)) best = k;
  return best;
}

function seatOf(ctx) {
  for (let k = 0; k < MAX; k++) if (ctx.seats[k] === ctx.uid) return k;
  return -1;
}

function rank(c) { return c[0]; }
function suitOf(c) { return c[1]; }

function topCard(s) { return s.pile.slice(-2); }

function playable(s, card) {
  const top = topCard(s);
  if (!top) return false;
  if (rank(card) === '8') return true;
  if (suitOf(card) === s.ws) return true;
  return rank(card) === rank(top) && rank(top) !== '8';
}

function cardsOf(h) {
  const out = [];
  for (let i = 0; i + 1 < h.length; i += 2) out.push(h.slice(i, i + 2));
  return out;
}

function nextSeat(s, seat) {
  const idx = s.ord.indexOf(String(seat));
  if (idx < 0 || !s.ord.length) return -1;
  return Number(s.ord[(idx + 1) % s.ord.length]);
}

function deal(prev, ctx, fresh) {
  const players = seated(ctx);
  const round = fresh ? 1 : (prev ? prev.round : 0) + 1;
  const ord = players.join('');
  const cards = [];
  for (const r of RANKS) for (const su of SUITS) cards.push(r + su);
  shuffle(cards);
  const per = ord.length === 2 ? 7 : 5;
  const hands = {};
  for (const k of players) hands[k] = '';
  for (let i = 0; i < per; i++) for (const k of players) hands[k] += cards.pop();
  let starter = cards.length - 1;
  while (starter > 0 && rank(cards[starter]) === '8') starter--;
  const first = cards.splice(starter, 1)[0];
  const uids = {};
  for (const k of players) uids[k] = ctx.seats[k];
  const roomPatch = { started: true, er: 0, ea: 0 };
  for (let k = 0; k < MAX; k++) roomPatch['r' + k] = false;
  return {
    state: {
      game: 'crazyeights', started: true, v: (prev ? prev.v : 0) + 1, round, ord, deck: cards.join(''), pile: first,
      ws: suitOf(first), turn: Number(ord[(round - 1) % ord.length]), winner: -1, moves: 0, hands, uids,
    },
    roomPatch,
  };
}

function toLobby(s, clearSeat) {
  const roomPatch = { started: false, er: 0 };
  for (let k = 0; k < MAX; k++) roomPatch['r' + k] = false;
  if (clearSeat >= 0) { roomPatch['n' + clearSeat] = ''; roomPatch['u' + clearSeat] = ''; }
  return {
    state: { game: 'crazyeights', started: false, v: s.v + 1, round: s.round, ord: '', deck: '', pile: '', ws: 'S', turn: -1, winner: -1, moves: 0, hands: {}, uids: {} },
    roomPatch,
  };
}

function apply(cur, body, ctx) {
  const action = body.action;
  const me = seatOf(ctx);
  if (me < 0) fail('You are not in this game.', 403);
  const s = cur && typeof cur === 'object' ? JSON.parse(JSON.stringify(cur)) : null;
  if (s) {
    const clean = (o) => { const r = {}; for (let k = 0; k < MAX; k++) if (o && o[k]) r[k] = o[k]; return r; };
    s.hands = clean(s.hands);
    s.uids = clean(s.uids);
    s.ord = s.ord || ''; s.deck = s.deck || ''; s.pile = s.pile || '';
  }
  const running = !!s && s.started === true;

  if (action === 'start') {
    if (running) fail('The game has already started.');
    if (hostSeat(ctx) !== me) fail('Only the host can start the game.', 403);
    if (seated(ctx).length < 2) fail('You need at least 2 players.');
    return deal(s, ctx, true);
  }
  if (!running) fail('The game is not running.');

  if (action === 'next') {
    if (s.winner < 0) fail('The round is not over.');
    if (hostSeat(ctx) !== me) fail('Only the host can deal the next round.', 403);
    for (const k of seated(ctx)) if (!ctx.ready[k]) fail('Not everybody is ready.');
    return deal(s, ctx, false);
  }

  if (action === 'lobby') {
    if (hostSeat(ctx) !== me) fail('Only the host can do that.', 403);
    return toLobby(s, -1);
  }

  if (action === 'remove') {
    const seat = Number(body.seat);
    if (!Number.isInteger(seat) || seat < 0 || seat >= MAX) fail('Bad seat.');
    const idx = s.ord.indexOf(String(seat));
    if (idx < 0) fail('That player is not in the game.');
    const gone = !ctx.seats[seat];
    const voted = ctx.room.er && ctx.room.erT === seat && ctx.room.ea !== ctx.room.er && s.turn === seat && s.winner < 0;
    if (!(seat === me || gone || voted)) fail('You cannot remove that player.', 403);
    let nextTurn = s.turn;
    if (s.turn === seat) nextTurn = nextSeat(s, seat);
    s.deck = (s.hands[seat] || '') + s.deck;
    delete s.hands[seat];
    s.ord = s.ord.slice(0, idx) + s.ord.slice(idx + 1);
    if (s.ord.length <= 1) return toLobby(s, seat);
    s.turn = nextTurn === seat ? -1 : nextTurn;
    s.moves += 1;
    s.v += 1;
    const roomPatch = { er: 0 };
    roomPatch['n' + seat] = '';
    roomPatch['u' + seat] = '';
    return { state: s, roomPatch };
  }

  if (s.winner >= 0) fail('The round is over.');
  if (s.turn !== me) fail('It is not your turn.');
  const hand = s.hands[me] || '';

  if (action === 'play') {
    const card = String(body.card || '');
    const at = cardsOf(hand).indexOf(card);
    if (at < 0) fail('You do not have that card.');
    if (!playable(s, card)) fail('That card cannot be played now.');
    s.hands[me] = hand.slice(0, at * 2) + hand.slice(at * 2 + 2);
    s.pile += card;
    s.ws = rank(card) === '8' && SUITS.includes(String(body.suit)) ? String(body.suit) : suitOf(card);
    s.moves += 1;
    s.v += 1;
    if (s.hands[me].length === 0) s.winner = me;
    else s.turn = nextSeat(s, me);
    return { state: s, roomPatch: {} };
  }

  const hasPlayable = cardsOf(hand).some((c) => playable(s, c));
  if (action === 'draw') {
    if (hasPlayable) fail('You can play a card.');
    if (s.deck.length < 2 && s.pile.length > 2) {
      const rest = [];
      for (let i = 0; i + 3 < s.pile.length; i += 2) rest.push(s.pile.slice(i, i + 2));
      shuffle(rest);
      s.deck += rest.join('');
      s.pile = s.pile.slice(-2);
    }
    if (s.deck.length < 2) fail('The deck is empty.');
    s.hands[me] = hand + s.deck.slice(-2);
    s.deck = s.deck.slice(0, -2);
    s.moves += 1;
    s.v += 1;
    return { state: s, roomPatch: {} };
  }
  if (action === 'pass') {
    if (hasPlayable || s.deck.length >= 2 || s.pile.length > 2) fail('You cannot pass.');
    s.turn = nextSeat(s, me);
    s.moves += 1;
    s.v += 1;
    return { state: s, roomPatch: {} };
  }
  fail('Unknown action.');
}

function publicView(s) {
  const o = {
    game: 'crazyeights', started: s.started === true, v: s.v, round: s.round, ord: s.ord, dc: s.pile, ws: s.ws,
    turn: s.turn, winner: s.winner, mv: s.moves, dkc: Math.floor(s.deck.length / 2),
  };
  for (let k = 0; k < MAX; k++) o['hc' + k] = Math.floor(((s.hands[k] || '').length) / 2);
  return o;
}

function privateViews(s) {
  const out = {};
  for (const k of Object.keys(s.uids || {})) if (s.uids[k]) out[s.uids[k]] = { v: s.v, h: (s.hands && s.hands[k]) || '' };
  return out;
}

module.exports = { apply, publicView, privateViews, MAX, FORFEIT_MIN_MOVES };
