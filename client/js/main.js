const TICK_MS = 50;
const SPRITE_SCALE = 2;
const WATER_COLOR = '#1d5f8a';
const ICE_FILL = 0xe8f6fc;
const ICE_EDGE = 0x8fd0f5;
const COLORS = ['red', 'blue', 'green', 'yellow', 'purple', 'orange', 'pink', 'cyan'];
const LABEL_STYLE = { fontFamily: 'monospace', fontSize: '14px', color: '#ffffff', stroke: '#0d1f3c', strokeThickness: 4 };

class GameScene extends Phaser.Scene {
  constructor() {
    super('game');
    this.penguins = new Map();
    this.infos = new Map();
  }

  preload() {
    for (const c of COLORS) {
      this.load.spritesheet(`penguin_${c}`, `character/penguin_${c}.png`, { frameWidth: 32, frameHeight: 32 });
    }
  }

  create() {
    this.cameras.main.setBackgroundColor(WATER_COLOR);
    this.cameras.main.centerOn(0, 0);
    this.ice = this.add.graphics().setDepth(0);
    for (const c of COLORS) {
      this.anims.create({
        key: `drown_${c}`,
        frames: this.anims.generateFrameNumbers(`penguin_${c}`, { start: 136, end: 143 }),
        frameRate: 12,
        repeat: 0,
      });
    }
    this.scale.on('resize', () => this.fitCamera());
    this.keys = this.input.keyboard.addKeys({
      up: 'UP', down: 'DOWN', left: 'LEFT', right: 'RIGHT',
      w: 'W', a: 'A', s: 'S', d: 'D',
    });
    this.connect();
    this.time.addEvent({ delay: TICK_MS, loop: true, callback: () => this.sendInput() });
  }

  connect() {
    const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
    const name = new URLSearchParams(location.search).get('name') || '';
    this.ws = new WebSocket(`${scheme}://${location.host}/ws/game?name=${encodeURIComponent(name)}`);
    this.ws.onmessage = (event) => {
      const msg = JSON.parse(event.data);
      if (msg.type === 'WELCOME') {
        this.myId = msg.data.playerId;
        this.drawIce(msg.data.iceRadius);
      }
      if (msg.type === 'PLAYERS') {
        this.infos = new Map(msg.data.players.map((info) => [info.id, info]));
      }
      if (msg.type === 'STATE') {
        this.drawIce(msg.data.iceRadius);
        this.render(msg.data.players);
      }
    };
  }

  drawIce(radius) {
    if (radius === this.iceRadius) return;
    this.iceRadius = radius;
    this.ice.clear();
    this.ice.fillStyle(ICE_FILL, 1).fillCircle(0, 0, radius);
    this.ice.lineStyle(6, ICE_EDGE, 1).strokeCircle(0, 0, radius);
    this.fitCamera();
  }

  fitCamera() {
    if (!this.iceRadius) return;
    const cam = this.cameras.main;
    cam.setZoom(Math.min(cam.width, cam.height) / (this.iceRadius * 2 + 80));
    cam.centerOn(0, 0);
  }

  sendInput() {
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) return;
    const k = this.keys;
    const data = {
      up: k.up.isDown || k.w.isDown,
      down: k.down.isDown || k.s.isDown,
      left: k.left.isDown || k.a.isDown,
      right: k.right.isDown || k.d.isDown,
    };
    this.ws.send(JSON.stringify({ type: 'INPUT', v: 1, ts: Date.now(), data }));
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
      if (!p.alive) {
        this.fall(penguin, p.x, p.y);
        continue;
      }
      penguin.sprite.setPosition(p.x, p.y).setDepth(1 + p.y / 10000);
      penguin.label.setPosition(p.x, p.y - 30);
      penguin.you?.setPosition(p.x, p.y - 48);
    }
    for (const [id, penguin] of this.penguins) {
      if (!present.has(id)) {
        penguin.sprite.destroy();
        penguin.label.destroy();
        penguin.you?.destroy();
        this.penguins.delete(id);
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

  fall(penguin, x, y) {
    if (penguin.falling) return;
    penguin.falling = true;
    penguin.label.setVisible(false);
    penguin.you?.setVisible(false);
    penguin.sprite.setPosition(x, y);
    penguin.sprite.play(`drown_${penguin.info.color}`);
    penguin.sprite.once('animationcomplete', () => penguin.sprite.setVisible(false));
  }
}

new Phaser.Game({
  type: Phaser.AUTO,
  scale: { mode: Phaser.Scale.RESIZE, width: window.innerWidth, height: window.innerHeight },
  pixelArt: true,
  scene: GameScene,
});