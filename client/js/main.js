const TICK_MS = 50;
const SPRITE_SCALE = 2;
const WATER_COLOR = '#1d5f8a';
const ICE_FILL = 0xe8f6fc;
const ICE_EDGE = 0x8fd0f5;
const DOOMED_FILL = 0xb4c4ee;
const WARN_COLOR = 0xff5a4f;
const MIN_VIEW_RADIUS = 60;
const DT = TICK_MS / 1000;
const ACCEL = 900;
const MAX_SPEED = 220;
const FRICTION = 0.94;
const DASH_CHARGE_TICKS = 20;
const DASH_MIN_TICKS = 3;
const DASH_MIN_SPEED = 180;
const DASH_MAX_SPEED = 450;
const CHARGE_ACCEL_MULT = 0.5;
const DASH_COOLDOWN_TICKS = 40;
const INTERP_MS = 100;
const DASH_SLIDE_SPEED = 240;
const SMOOTH_MS = 120;
const SNAP_DISTANCE = 80;
const MAX_PENDING = 40;
const SNAPS_KEPT = 20;
const REJOIN_MS = 15000;
const REJOIN_RETRY_MS = 1000;
const COLORS = ['red', 'blue', 'green', 'yellow', 'purple', 'orange', 'pink', 'cyan'];
const DIRS = ['down', 'up', 'left', 'right'];
const PUSH_FIRST_FRAME = 72;
const HURT_FIRST_FRAME = 104;
const ICE_MIN = 110;
const SHRINK_WARN_MS = 3000;
const GO_MS = 800;
const SLIDE_FIRST_FRAME = 40;
const DASH_SLIDE_MS = 450;
const BAR_WIDTH = 32;
const CHARGE_COLOR = 0x8fd0f5;
const FULL_CHARGE_COLOR = 0xffd84a;
const COOLDOWN_COLOR = 0x6d7f99;
const HOLE_WARN_MS = 2000;
const HOLE_ART_SIZE = 28;
const CRACK_ART_SIZE = 30;
const LOG_LINES = 3;
const LOG_MS = 7000;
const HIT_FX_GAP_MS = 250;
const HIT_SFX_GAP_MS = 350;
const HARD_HIT = 120;
const SPLASH_COLOR = 0xd8f2ff;
const ICE_CHIP_COLOR = 0x6fa8d6;
const $ = (id) => document.getElementById(id);
const LABEL_STYLE = { fontFamily: 'monospace', fontSize: '14px', color: '#ffffff', stroke: '#0d1f3c', strokeThickness: 4 };

function step(s, input) {
  s.vx *= FRICTION;
  s.vy *= FRICTION;
  const ax = (input.right ? 1 : 0) - (input.left ? 1 : 0);
  const ay = (input.down ? 1 : 0) - (input.up ? 1 : 0);
  const len = Math.hypot(ax, ay);
  dash(s, input, ax, ay, len);
  if (len > 0) {
    const before = Math.hypot(s.vx, s.vy);
    const accel = ACCEL * (s.charge > 0 ? CHARGE_ACCEL_MULT : 1);
    s.vx += (ax / len) * accel * DT;
    s.vy += (ay / len) * accel * DT;
    const limit = Math.max(MAX_SPEED, before);
    const speed = Math.hypot(s.vx, s.vy);
    if (speed > limit) {
      s.vx *= limit / speed;
      s.vy *= limit / speed;
    }
  }
  s.x += s.vx * DT;
  s.y += s.vy * DT;
  if (s.cd > 0) s.cd--;
}

function dash(s, input, ax, ay, len) {
  if (input.slide && s.cd <= 0) {
    s.charge = Math.min(DASH_CHARGE_TICKS, s.charge + 1);
    return;
  }
  if (s.charge === 0) return;
  const charged = s.charge;
  s.charge = 0;
  if (input.slide || charged < DASH_MIN_TICKS) return;
  let dx = ax;
  let dy = ay;
  let dl = len;
  if (dl === 0) {
    dx = s.vx;
    dy = s.vy;
    dl = Math.hypot(dx, dy);
  }
  if (dl < 1e-6) return;
  const power = charged / DASH_CHARGE_TICKS;
  const speed = DASH_MIN_SPEED + (DASH_MAX_SPEED - DASH_MIN_SPEED) * power;
  s.vx += (dx / dl) * speed;
  s.vy += (dy / dl) * speed;
  s.cd = DASH_COOLDOWN_TICKS;
}

const lerp = (a, b, t) => a + (b - a) * t;

class GameScene extends Phaser.Scene {
  constructor() {
    super('game');
    this.penguins = new Map();
    this.infos = new Map();
    this.phase = null;
    this.seq = 0;
    this.resetPrediction();
  }

  resetPrediction() {
    this.pending = [];
    this.pred = null;
    this.prevPred = null;
    this.predAt = 0;
    this.offset = { x: 0, y: 0 };
    this.snaps = [];
    this.sentAt = new Map();
  }

  preload() {
    this.load.atlas('tiles', 'tiles/tiles.png', 'tiles/tiles.json');

    for (const c of COLORS) {
      this.load.spritesheet(`penguin_${c}`, `character/penguin_${c}.png`, { frameWidth: 32, frameHeight: 32 });
    }
  }

  create() {
    this.cameras.main.setBackgroundColor(WATER_COLOR);
    this.cameras.main.centerOn(0, 0);
    this.ice = this.add.graphics().setDepth(0);
    this.bars = this.add.graphics().setDepth(3);
    this.add.graphics().fillStyle(0xffffff, 1).fillRect(0, 0, 3, 3).generateTexture('px', 3, 3).destroy();
    this.fx = this.add.particles(0, 0, 'px', {
      lifespan: 600,
      speed: { min: 50, max: 170 },
      scale: { start: 2.6, end: 0 },
      alpha: { start: 1, end: 0 },
      gravityY: 120,
      emitting: false,
    }).setDepth(4);
    this.holeSprites = new Map();
    this.crackSprites = new Map();
    this.anims.create({
      key: 'hole_open',
      frames: [1, 2, 3, 4].map((i) => ({ key: 'tiles', frame: `hole_${i}` })),
      frameRate: 12,
      repeat: 0,
    });
    for (const c of COLORS) {
      this.anims.create({
        key: `drown_${c}`,
        frames: this.anims.generateFrameNumbers(`penguin_${c}`, { start: 136, end: 143 }),
        frameRate: 12,
        repeat: 0,
      });
      DIRS.forEach((dir, row) => {
        this.addAnim(c, `push_${dir}`, PUSH_FIRST_FRAME + row * 8, 4, 12);
        this.addAnim(c, `hurt_${dir}`, HURT_FIRST_FRAME + row * 8, 2, 8);
        this.addAnim(c, `slide_${dir}`, SLIDE_FIRST_FRAME + row * 8, 3, 10, -1);
      });
      this.addAnim(c, 'cheer', PUSH_FIRST_FRAME, 4, 10, -1);
    }
    this.scale.on('resize', () => {
      if (!this.winner) this.fitCamera();
    });
    this.keys = this.input.keyboard.addKeys({
      up: 'UP', down: 'DOWN', left: 'LEFT', right: 'RIGHT',
      w: 'W', a: 'A', s: 'S', d: 'D', space: 'SPACE',
    });

    window.addEventListener('keydown', () => audio.unlock());
    window.addEventListener('pointerdown', () => audio.unlock());
    this.input.keyboard.on('keydown-M', () => {
      if (document.activeElement?.tagName !== 'INPUT') toggleMute();
    });
    $('h-mute').onclick = () => toggleMute();
    showMute();
    gameScene = this;
    this.input.keyboard.disableGlobalCapture();
    if (pendingMatch) this.play(pendingMatch);
    this.time.addEvent({ delay: TICK_MS, loop: true, callback: () => this.sendInput() });
  }

  addAnim(color, name, first, count, frameRate, repeat = 0) {
    this.anims.create({
      key: `${name}_${color}`,
      frames: this.anims.generateFrameNumbers(`penguin_${color}`, { start: first, end: first + count - 1 }),
      frameRate,
      repeat,
    });
  }

  play(found) {
    this.leave();
    this.input.keyboard.enableGlobalCapture();
    this.found = found;
    this.connect(found.serverUrl);
  }

  connect(serverUrl) {
    const found = this.found;
    const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
    const ws = new WebSocket(`${scheme}://${location.host}${serverUrl}`);
    this.ws = ws;
    ws.onopen = () => this.send('HELLO', { matchId: found.matchId, token: found.token });
    ws.onclose = () => {
      if (this.ws !== ws) return;
      this.ws = null;
      if (this.phase === 'FINISHED') return;
      this.rejoinUntil ??= Date.now() + REJOIN_MS;
      this.rejoin(found);
    };
    ws.onmessage = (event) => this.onMessage(JSON.parse(event.data));
  }

  async rejoin(found) {
    $('h-center').textContent = 'Connection lost, reconnecting...';
    $('h-center').classList.remove('big');
    while (this.found === found && Date.now() < this.rejoinUntil) {
      await new Promise((resolve) => setTimeout(resolve, REJOIN_RETRY_MS));
      if (this.found !== found) return;
      try {
        const res = await fetch('/api/rejoin', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ matchId: found.matchId, token: found.token }),
        });
        if (res.status === 404) break;
        if (res.ok) {
          this.connect((await res.json()).serverUrl);
          return;
        }
      } catch {
      }
    }
    if (this.found === found) {
      this.leave();
      showMenu('Lost the connection to the game');
    }
  }

  onMessage(msg) {
    if (msg.type === 'ERROR' && this.rejoinUntil) {
      this.ws?.close();
      return;
    }
    if (msg.type === 'ERROR') {
      this.leave();
      showMenu(msg.data.message);
      return;
    }
    if (msg.type === 'WELCOME') {
      this.myId = msg.data.playerId;
      this.rejoinUntil = null;
      this.pred = null;
      this.pending = [];
      this.drawIce(msg.data.iceRadius);
    }
    if (msg.type === 'PLAYERS') {
      this.infos = new Map(msg.data.players.map((info) => [info.id, info]));
    }
    if (msg.type === 'COLLISION') {
      this.showHit(msg.data);
    }
    if (msg.type === 'DASH') {
      this.onDash(msg.data);
    }
    if (msg.type === 'PLAYER_FELL') {
      this.onFell(msg.data);
    }
    if (msg.type === 'ICE_SHRINK_WARNING') {
      sfx.shrinkWarn();
      this.warn = { radius: msg.data.newRadius, until: Date.now() + msg.data.inMs + 200 };
      this.drawIce(this.iceRadius, true);
    }
    if (msg.type === 'ICE_SHRINK') {
      this.warn = null;
      sfx.shrink()
      this.cameras.main.shake(250, 0.002);
    }
    if (msg.type === 'COUNTDOWN') {
      this.onCountdown(msg.data.secondsLeft);
    }
    if (msg.type === 'STATE') {
      this.onState(msg.data);
    }
    if (msg.type === 'GAME_OVER') {
      this.onGameOver(msg.data);
    }
  }

  leave() {
    this.found = null;
    this.rejoinUntil = null;
    if (this.ws) {
      this.ws.onclose = null;
      this.ws.close();
      this.ws = null;
    }
    this.input.keyboard.disableGlobalCapture();
    this.clearRound();
    this.phase = null;
    this.myId = null;
    this.infos = new Map();
  }

  send(type, data) {
    if (this.ws?.readyState === WebSocket.OPEN) this.ws.send(JSON.stringify({ type, v: 1, ts: Date.now(), data }));
  }

  onState(state) {
    this.phase = state.phase;
    const now = performance.now();
    this.snaps.push({ t: now, players: new Map(state.players.map((p) => [p.id, p])) });
    if (this.snaps.length > SNAPS_KEPT) this.snaps.shift();
    this.reconcile(state, now);
    const warnOver = this.warn && Date.now() > this.warn.until;
    if (warnOver) this.warn = null;
    this.drawIce(state.iceRadius, warnOver);
    this.syncHoles(state.holes, state.cracks);
    this.render(state.players);
    this.updateHud(state);
  }

  onCountdown(secondsLeft) {
    if (secondsLeft === 0) {
      this.goUntil = Date.now() + GO_MS;
      sfx.go();
    } else {
      this.countdown = secondsLeft;
      sfx.beep();
    }
  }

  onDash(dash) {
    this.fx.setParticleTint(ICE_CHIP_COLOR);
    this.fx.explode(6, dash.x, dash.y);
    if (dash.playerId === this.myId) sfx.dash();
  }

  onFell(fell) {
    const penguin = this.penguins.get(fell.playerId);
    if (penguin && fell.reason !== 'left') {
      this.fx.setParticleTint(SPLASH_COLOR);
      this.fx.explode(14, penguin.sprite.x, penguin.sprite.y);
      sfx.splash();
      this.cameras.main.shake(100, 0.0015);
    }
    const who = this.nameOf(fell.playerId);
    const how = { hole: 'fell through a hole', left: 'left the match' }[fell.reason] || 'fell into the water';
    logLine(fell.pushedBy ? `${this.nameOf(fell.pushedBy)} pushed ${who} into the water!` : `${who} ${how}`);

    if (fell.playerId === this.myId && fell.reason !== 'left') {
      const by = fell.pushedBy ? `${this.nameOf(fell.pushedBy)} pushed you in!` : 'You fell in!';
      $('h-dead').textContent = `${by} Place: ${fell.place}/${this.infos.size}`;
      this.deadTimer = setTimeout(() => $('h-dead').classList.remove('hidden'), 900);
    }
  }

  nameOf(id) {
    return this.infos.get(id)?.name ?? '?';
  }

  updateHud(state) {
    const alive = state.players.filter((p) => p.alive).length;
    $('h-time').textContent = formatTime(state.timeLeftMs);
    $('h-alive').textContent = state.phase === 'RUNNING' ? `Alive: ${alive}/${state.players.length}` : '';
    this.updateShrinkHud(state);

    let text = '';
    let big = false;
    if (state.phase === 'WAITING') {
      text = 'Waiting for players...';
    } else if (state.phase === 'COUNTDOWN') {
      text = String(this.countdown);
      big = true;
    } else if (state.phase === 'RUNNING') {
      if (Date.now() < this.goUntil) {
        text = 'GO!';
        big = true;
      }
    }
    $('h-center').textContent = text;
    $('h-center').classList.toggle('big', big);
  }

  updateShrinkHud(state) {
    const time = $('h-time');
    const shrink = $('h-shrink');
    const running = state.phase === 'RUNNING';
    const sudden = running && state.timeLeftMs <= 0;
    time.classList.toggle('sd', sudden);
    if (sudden) time.textContent = 'SUDDEN DEATH';
    if (!running) {
      shrink.textContent = '';
      shrink.classList.remove('blink');
    } else if (sudden) {
      shrink.textContent = 'The ice is vanishing!';
      shrink.classList.add('blink');
    } else {
      const label = state.iceRadius <= ICE_MIN ? 'Sudden death in' : 'Ice shrinks in';
      shrink.textContent = `${label} ${formatTime(state.nextShrinkInMs)}`;
      shrink.classList.toggle('blink', state.nextShrinkInMs <= SHRINK_WARN_MS);
    }
  }

  onGameOver(result) {
    clearTimeout(this.deadTimer);
    $('h-dead').classList.add('hidden');
    if (result.winnerId === this.myId) sfx.win();
    else if (this.infos.has(this.myId)) sfx.lose();
    const winner = this.penguins.get(result.winnerId);
    if (winner) this.celebrate(winner);
    const winnerName = result.ranking.find((r) => r.playerId === result.winnerId)?.name;
    $('o-title').textContent = result.winnerId === this.myId ? 'YOU WIN!' : winnerName ? `Winner: ${winnerName}` : 'Draw';

    const table = $('o-table');
    table.replaceChildren(row('th', ['Place', 'Name', 'Pushes', 'Survived']));
    for (const r of result.ranking) {
      const tr = row('td', [r.place, r.bot ? `${r.name} (bot)` : r.name, r.pushes, formatTime(r.survivedMs)]);
      if (r.playerId === result.winnerId) tr.classList.add('win');
      if (r.playerId === this.myId) tr.classList.add('me');
      table.appendChild(tr);
    }
    $('h-center').textContent = '';
    this.overTimer = setTimeout(() => $('over').classList.remove('hidden'), 1500);
  }

  celebrate(penguin) {
    this.winner = penguin;
    penguin.jumpY = 0;
    penguin.sprite.play(`cheer_${penguin.info.color}`);
    penguin.cheer = this.tweens.add({ targets: penguin, jumpY: 14, yoyo: true, repeat: -1, duration: 280, ease: 'Sine.easeOut' });
    const cam = this.cameras.main;
    cam.pan(penguin.sprite.x, penguin.sprite.y, 800, 'Sine.easeInOut');
    cam.zoomTo(2.5, 800, 'Sine.easeInOut');
  }

  clearRound() {
    clearTimeout(this.overTimer);
    clearTimeout(this.deadTimer);
    $('over').classList.add('hidden');
    $('h-dead').classList.add('hidden');
    $('h-log').replaceChildren();
    for (const penguin of this.penguins.values()) this.removePenguin(penguin);
    this.penguins.clear();
    this.winner = null;
    this.warn = null;
    this.resetPrediction();
    $('h-ping').textContent = '';
    this.fitCamera();
  }

  drawIce(radius, force = false) {
    if (radius === this.iceRadius && !force) return;
    const shrankBy = (this.iceRadius ?? radius) - radius;
    this.iceRadius = radius;
    this.ice.clear();
    if (this.warn) {
      this.ice.fillStyle(DOOMED_FILL, 1).fillCircle(0, 0, radius);
      this.ice.fillStyle(ICE_FILL, 1).fillCircle(0, 0, this.warn.radius);
    } else {
      this.ice.fillStyle(ICE_FILL, 1).fillCircle(0, 0, radius);
    }
    this.ice.lineStyle(6, ICE_EDGE, 1).strokeCircle(0, 0, radius);
    if (this.warn) this.ice.lineStyle(3, WARN_COLOR, 0.8).strokeCircle(0, 0, this.warn.radius);
    this.fitCamera(shrankBy > 20 ? 600 : 0);
  }

  fitCamera(duration = 0) {
    if (!this.iceRadius || this.winner) return;
    const cam = this.cameras.main;
    const r = Math.max(this.iceRadius, MIN_VIEW_RADIUS);
    const zoom = Math.min(cam.width, cam.height) / (r * 2 + 80);
    if (duration > 0) cam.zoomTo(zoom, duration, 'Sine.easeInOut');
    else cam.setZoom(zoom);
    cam.centerOn(0, 0);
  }

  sendInput() {
    if (!this.myId || !this.pred || this.ws?.readyState !== WebSocket.OPEN) return;

    const k = this.keys;
    const data = {
      up: k.up.isDown || k.w.isDown,
      down: k.down.isDown || k.s.isDown,
      left: k.left.isDown || k.a.isDown,
      right: k.right.isDown || k.d.isDown,
      slide: k.space.isDown,
      seq: ++this.seq,
    };
    this.send('INPUT', data);
    const now = performance.now();
    this.sentAt.set(data.seq, now);
    this.pending.push(data);
    if (this.pending.length > MAX_PENDING) this.pending.shift();
    this.offset = this.currentOffset(now);
    this.prevPred = { ...this.pred };
    step(this.pred, data);
    this.predAt = now;
  }

  reconcile(state, now) {
    const me = state.players.find((p) => p.id === this.myId);
    const you = state.you;
    if (!you || state.phase !== 'RUNNING' || !me?.alive) {
      this.pred = null;
      this.pending = [];
      return;
    }
    const sent = this.sentAt.get(you.ack);
    if (sent !== undefined) {
      $('h-ping').textContent = `ping ${Math.round(now - sent)} ms`;
      for (const seq of this.sentAt.keys()) if (seq <= you.ack) this.sentAt.delete(seq);
    }
    this.pending = this.pending.filter((input) => input.seq > you.ack);
    const fresh = { x: you.x, y: you.y, vx: you.vx, vy: you.vy, charge: you.charge, cd: you.cd };
    for (const input of this.pending) step(fresh, input);
    if (!this.pred) {
      this.pred = fresh;
      this.prevPred = { ...fresh };
      this.predAt = now;
      this.offset = { x: 0, y: 0 };
      return;
    }
    const ex = this.pred.x - fresh.x;
    const ey = this.pred.y - fresh.y;
    const offset = this.currentOffset(now);
    if (Math.hypot(offset.x + ex, offset.y + ey) > SNAP_DISTANCE) {
      this.offset = { x: 0, y: 0 };
      this.prevPred = { ...fresh };
    } else {
      this.offset = { x: offset.x + ex, y: offset.y + ey };
      this.prevPred.x -= ex;
      this.prevPred.y -= ey;
    }
    this.offsetAt = now;
    this.pred = fresh;
  }

  currentOffset(now) {
    const fade = Math.exp(-(now - (this.offsetAt ?? now)) / SMOOTH_MS);
    this.offsetAt = now;
    return { x: this.offset.x * fade, y: this.offset.y * fade };
  }

  predictedPosition(now) {
    const t = Math.min(1, Math.max(0, (now - this.predAt) / TICK_MS));
    const offset = this.currentOffset(now);
    this.offset = offset;
    return {
      x: lerp(this.prevPred.x, this.pred.x, t) + offset.x,
      y: lerp(this.prevPred.y, this.pred.y, t) + offset.y,
      charge: Math.round((this.pred.charge * 100) / DASH_CHARGE_TICKS),
      cooldown: Math.round((this.pred.cd * 100) / DASH_COOLDOWN_TICKS),
    };
  }

  interpolated(id, now) {
    const at = now - INTERP_MS;
    const snaps = this.snaps;
    let i = snaps.length - 1;
    while (i > 0 && snaps[i - 1].t > at) i--;
    const b = snaps[i]?.players.get(id);
    const a = i > 0 ? snaps[i - 1].players.get(id) : null;
    if (!b) return null;
    if (!a || snaps[i].t <= at) return b;
    const t = Math.min(1, Math.max(0, (at - snaps[i - 1].t) / (snaps[i].t - snaps[i - 1].t)));
    return { ...b, x: lerp(a.x, b.x, t), y: lerp(a.y, b.y, t) };
  }

  update() {
    if (!this.snaps.length) return;
    const now = performance.now();
    const last = this.snaps[this.snaps.length - 1].players;
    this.bars.clear();
    for (const [id, penguin] of this.penguins) {
      const p = last.get(id);
      if (!p || !p.alive || penguin.falling) continue;
      const shown = id === this.myId && this.pred ? this.predictedPosition(now) : this.interpolated(id, now);
      if (!shown) continue;
      const dx = shown.x - penguin.sprite.x;
      const dy = shown.y - (penguin.sprite.y + (penguin.jumpY || 0));
      const elapsed = Math.max(1, now - (penguin.shownAt ?? now - TICK_MS));
      const speed = (Math.hypot(dx, dy) * 1000) / elapsed;
      if (penguin.charge > 0 && shown.charge === 0) penguin.dashAt = now;
      if (penguin.dashAt && now - penguin.dashAt < TICK_MS * 3 && speed > DASH_SLIDE_SPEED) {
        this.dashSlide(penguin, dx, dy);
        penguin.dashAt = null;
      }
      penguin.shownAt = now;
      penguin.charge = shown.charge;
      const y = shown.y - (penguin.jumpY || 0);
      penguin.sprite.setPosition(shown.x, y).setDepth(1 + shown.y / 10000);
      penguin.label.setPosition(shown.x, y - 30);
      penguin.you?.setPosition(shown.x, y - 48);
      this.drawBar(shown.x, y + 36, shown.charge, id === this.myId ? shown.cooldown : 0);
    }
  }

  render(players) {
    const present = new Set();
    for (const p of players) {
      const info = this.infos.get(p.id);
      if (!info) continue;
      present.add(p.id);
      let penguin = this.penguins.get(p.id);
      if (!penguin) {
        penguin = this.addPenguin(info, p.x, p.y);
        this.penguins.set(p.id, penguin);
      }
      if (!p.alive) this.fall(penguin, p.x, p.y);
    }
    for (const [id, penguin] of this.penguins) {
      if (!present.has(id)) {
        this.removePenguin(penguin);
        this.penguins.delete(id);
      }
    }
  }

  drawBar(x, y, charge, cooldown) {
    const value = charge > 0 ? charge : cooldown;
    if (value <= 0) return;
    const color = charge >= 100 ? FULL_CHARGE_COLOR : charge > 0 ? CHARGE_COLOR : COOLDOWN_COLOR;
    this.bars.fillStyle(0x0d1f3c, 0.8).fillRect(x - BAR_WIDTH / 2 - 1, y - 1, BAR_WIDTH + 2, 6);
    this.bars.fillStyle(color, 1).fillRect(x - BAR_WIDTH / 2, y, (BAR_WIDTH * value) / 100, 4);
  }

  dashSlide(penguin, dx, dy) {
    if (penguin.falling) return;
    const sprite = penguin.sprite;
    sprite.play(`slide_${this.direction(dx, dy)}_${penguin.info.color}`);
    this.time.delayedCall(DASH_SLIDE_MS, () => {
      if (!penguin.falling && sprite.anims.currentAnim?.key.startsWith('slide')) sprite.stop().setFrame(0);
    });
  }

  syncHoles(holes, cracks) {
    const holeIds = new Set(holes.map((h) => h.id));
    for (const h of holes) {
      if (this.holeSprites.has(h.id)) continue;
      if (this.crackSprites.has(h.id)) sfx.hole();
      this.crackSprites.get(h.id)?.destroy();
      this.crackSprites.delete(h.id);
      const sprite = this.add.sprite(h.x, h.y, 'tiles', 'hole_1').setDepth(0.5).setScale((h.r * 2) / HOLE_ART_SIZE);
      sprite.play('hole_open');
      this.holeSprites.set(h.id, sprite);
    }
    for (const [id, sprite] of this.holeSprites) {
      if (!holeIds.has(id)) {
        sprite.destroy();
        this.holeSprites.delete(id);
      }
    }

    const crackIds = new Set(cracks.map((c) => c.id));
    for (const c of cracks) {
      let sprite = this.crackSprites.get(c.id);
      if (!sprite) {
        if (c.inMs > HOLE_WARN_MS - 300) sfx.crack();
        sprite = this.add.image(c.x, c.y, 'tiles', 'crack_1').setDepth(0.5).setRotation(c.id * 1.7);
        this.crackSprites.set(c.id, sprite);
      }
      const done = 1 - c.inMs / HOLE_WARN_MS;
      sprite.setFrame(done < 0.34 ? 'crack_1' : done < 0.67 ? 'crack_2' : 'crack_3');
      sprite.setScale(((c.r * 2) / CRACK_ART_SIZE) * (0.5 + 0.5 * done)).setAlpha(0.6 + 0.4 * done);
    }
    for (const [id, sprite] of this.crackSprites) {
      if (!crackIds.has(id)) {
        sprite.destroy();
        this.crackSprites.delete(id);
      }
    }
  }

  addPenguin(info, x, y) {
    const sprite = this.add.sprite(x, y, `penguin_${info.color}`, 0).setScale(SPRITE_SCALE);
    const label = this.add.text(x, y - 30, info.name, LABEL_STYLE).setOrigin(0.5, 1).setDepth(2);
    const you = info.id === this.myId
      ? this.add.text(x, y - 48, 'YOU', { ...LABEL_STYLE, color: '#ffd84a' }).setOrigin(0.5, 1).setDepth(2)
      : null;
    return { info, sprite, label, you };
  }

  removePenguin(penguin) {
    penguin.cheer?.remove();
    penguin.sprite.destroy();
    penguin.label.destroy();
    penguin.you?.destroy();
  }

  showHit(hit) {
    const pusher = this.penguins.get(hit.pusherId);
    const victim = this.penguins.get(hit.victimId);
    if (!pusher || !victim) return;
    const dx = victim.sprite.x - pusher.sprite.x;
    const dy = victim.sprite.y - pusher.sprite.y;
    this.act(pusher, 'push', this.direction(dx, dy));
    this.act(victim, 'hurt', this.direction(-dx, -dy));

    const now = this.time.now;
    if (now - (victim.lastHitFx || 0) > HIT_FX_GAP_MS) {
      this.fx.setParticleTint(ICE_CHIP_COLOR);
      this.fx.explode(Math.min(10, 4 + Math.round(hit.power / 40)), hit.x, hit.y);
      victim.lastHitFx = now;
    }
    if (now - (victim.lastHitSfx || 0) > HIT_SFX_GAP_MS) {
      sfx.hit(hit.power);
      victim.lastHitSfx = now;
    }
    if (hit.victimId === this.myId && hit.power > HARD_HIT) this.cameras.main.shake(100, 0.004);
  }

  direction(dx, dy) {
    if (Math.abs(dx) > Math.abs(dy)) return dx < 0 ? 'left' : 'right';
    return dy < 0 ? 'up' : 'down';
  }

  act(penguin, action, dir) {
    if (penguin.falling) return;
    penguin.sprite.play(`${action}_${dir}_${penguin.info.color}`);
    penguin.sprite.once('animationcomplete', () => {
      if (!penguin.falling) penguin.sprite.setFrame(0);
    });
  }

  fall(penguin, x, y) {
    if (penguin.falling) return;
    penguin.falling = true;
    penguin.label.setVisible(false);
    penguin.you?.setVisible(false);
    penguin.sprite.setPosition(x, y);
    penguin.sprite.off('animationcomplete');
    penguin.sprite.play(`drown_${penguin.info.color}`);
    penguin.sprite.once('animationcomplete', () => penguin.sprite.setVisible(false));
  }
}

let gameScene = null;
let pendingMatch = null;

function startMatch(found) {
  if (gameScene) gameScene.play(found);
  else pendingMatch = found;
}

function leaveMatch() {
  gameScene?.leave();
}

function logLine(text) {
  const log = $('h-log');
  const div = document.createElement('div');
  div.textContent = text;
  log.appendChild(div);
  while (log.children.length > LOG_LINES) log.firstChild.remove();
  setTimeout(() => div.remove(), LOG_MS);
}

function toggleMute() {
  audio.setMuted(!audio.isMuted());
  showMute();
}

function showMute() {
  $('h-mute').textContent = audio.isMuted() ? 'Sound: off (M)' : 'Sound: on (M)';
  $('h-mute').classList.toggle('off', audio.isMuted());
}

function formatTime(ms) {
  const s = Math.ceil(ms / 1000);
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}

function row(cell, values) {
  const tr = document.createElement('tr');
  values.forEach((value, i) => {
    const el = document.createElement(cell);
    el.textContent = value;
    if (i >= 2) el.className = 'n';
    tr.appendChild(el);
  });
  return tr;
}

new Phaser.Game({
  type: Phaser.AUTO,
  scale: { mode: Phaser.Scale.RESIZE, width: window.innerWidth, height: window.innerHeight },
  pixelArt: true,
  scene: GameScene,
});