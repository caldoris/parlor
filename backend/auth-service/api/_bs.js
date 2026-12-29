const N = 10;
const LEN = [5, 4, 3, 3, 2];

function fail(msg, status = 400) {
  const e = new Error(msg);
  e.status = status;
  throw e;
}

function sideOf(ctx) {
  if (ctx.seats[0] === ctx.uid) return 'X';
  if (ctx.seats[1] === ctx.uid) return 'O';
  return '';
}

function validFleet(f) {
  if (typeof f !== 'string' || f.length !== N * N) return false;
  for (let i = 0; i < LEN.length; i++) {
    const letter = String.fromCharCode(65 + i);
    const cells = [];
    for (let c = 0; c < f.length; c++) if (f[c] === letter) cells.push(c);
    if (cells.length !== LEN[i]) return false;
    const horizontal = cells.every((c) => Math.floor(c / N) === Math.floor(cells[0] / N));
    const vertical = cells.every((c) => c % N === cells[0] % N);
    if (!horizontal && !vertical) return false;
    const step = horizontal ? 1 : N;
    for (let k = 1; k < cells.length; k++) if (cells[k] - cells[k - 1] !== step) return false;
  }
  for (const ch of f) if (ch !== '.' && !(ch >= 'A' && ch <= 'E')) return false;
  return true;
}

function sunk(fleet, shots, ship) {
  const letter = String.fromCharCode(65 + ship);
  let any = false;
  for (let i = 0; i < fleet.length; i++) {
    if (fleet[i] === letter) {
      any = true;
      if (shots[i] !== 'h') return false;
    }
  }
  return any;
}

function allSunk(fleet, shots) {
  let any = false;
  for (let i = 0; i < fleet.length; i++) {
    if (fleet[i] !== '.') {
      any = true;
      if (shots[i] !== 'h') return false;
    }
  }
  return any;
}

const blankShots = () => '.'.repeat(N * N);

function fresh(prev, round, starter) {
  return {
    game: 'battleship', started: true, v: (prev ? prev.v : 0) + 1, round, turn: starter, winner: '',
    fX: '', fO: '', rX: false, rO: false, sX: blankShots(), sO: blankShots(), ls: -1, lb: '', lr: '', lsh: '',
  };
}

function apply(cur, body, ctx) {
  const me = sideOf(ctx);
  if (!me) fail('You are not in this game.', 403);
  const s = cur && typeof cur === 'object' ? JSON.parse(JSON.stringify(cur)) : null;
  const running = !!s && s.started === true;
  const host = me === 'X';
  const action = body.action;

  if (action === 'start') {
    if (running) fail('The game has already started.');
    if (!host) fail('Only the host can start the game.', 403);
    if (!ctx.seats[1]) fail('Waiting for a second player.');
    return { state: fresh(s, 1, 'X'), roomPatch: { started: true, rx: false, ro: false, er: 0, ea: 0 } };
  }
  if (!running) fail('The game is not running.');

  if (action === 'lobby') {
    if (!host) fail('Only the host can do that.', 403);
    const t = fresh(s, s.round, 'X');
    t.started = false;
    return { state: t, roomPatch: { started: false, rx: false, ro: false, er: 0 } };
  }

  if (action === 'next') {
    if (!host) fail('Only the host can start the next game.', 403);
    if (!s.winner) fail('The game is not over.');
    if (ctx.room.rx !== true || ctx.room.ro !== true) fail('Both players have to agree to a rematch.');
    const round = s.round + 1;
    return { state: fresh(s, round, round % 2 === 1 ? 'X' : 'O'), roomPatch: { rx: false, ro: false, er: 0, ea: 0, started: true } };
  }

  if (action === 'forfeit') {
    if (s.winner) fail('The game is over.');
    if (!(ctx.room.er && ctx.room.erBy === me && ctx.room.ea !== ctx.room.er)) fail('Nobody asked.', 403);
    s.winner = me;
    s.v += 1;
    return { state: s, roomPatch: { er: 0 } };
  }

  if (s.winner) fail('The game is over.');

  if (action === 'ready') {
    if (s['r' + me]) fail('You are already ready.');
    if (!validFleet(body.fleet)) fail('That fleet is not valid.');
    s['f' + me] = body.fleet;
    s['r' + me] = true;
    s.v += 1;
    return { state: s, roomPatch: {} };
  }

  if (action === 'fire') {
    if (!(s.rX && s.rO)) fail('Both fleets are not placed yet.');
    if (s.turn !== me) fail('It is not your turn.');
    const idx = Number(body.idx);
    if (!Number.isInteger(idx) || idx < 0 || idx >= N * N) fail('Bad cell.');
    const other = host ? 'O' : 'X';
    const shots = s['s' + me];
    if (shots[idx] !== '.') fail('You already fired there.');
    const fleet = s['f' + other];
    const hit = fleet[idx] !== '.';
    const next = shots.slice(0, idx) + (hit ? 'h' : 'm') + shots.slice(idx + 1);
    s['s' + me] = next;
    s.ls = idx;
    s.lb = me;
    s.lr = 'm';
    s.lsh = '';
    if (hit) {
      const ship = fleet.charCodeAt(idx) - 65;
      s.lr = sunk(fleet, next, ship) ? 's' : 'h';
      if (s.lr === 's') s.lsh = String.fromCharCode(65 + ship);
    }
    if (allSunk(fleet, next)) s.winner = me;
    else s.turn = other;
    s.v += 1;
    return { state: s, roomPatch: {} };
  }
  fail('Unknown action.');
}

function visible(fleet, shots, over) {
  if (!fleet) return '';
  if (over) return fleet;
  const out = fleet.split('');
  for (let i = 0; i < out.length; i++) {
    if (out[i] !== '.' && !sunk(fleet, shots, out[i].charCodeAt(0) - 65)) out[i] = '.';
  }
  return out.join('');
}

function publicView(s) {
  const over = !!s.winner;
  return {
    game: 'battleship', started: s.started === true, v: s.v, round: s.round, turn: s.turn, winner: s.winner,
    rH: s.rX, rG: s.rO, sH: s.sX, sG: s.sO, ls: s.ls, lb: s.lb, lr: s.lr, lsh: s.lsh,
    vH: visible(s.fX, s.sO, over), vG: visible(s.fO, s.sX, over),
  };
}

function privateViews() { return {}; }

module.exports = { apply, publicView, privateViews, validFleet };
