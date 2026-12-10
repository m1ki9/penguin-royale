const TICK_MS = 50;
const SPRITE_SCALE = 2;
const WATER_COLOR = '#1d5f8a';
const ICE_FILL = 0xe8f6fc;
const ICE_EDGE = 0x8fd0f5;

class GameScene extends Phaser.Scene {
  constructor() {
    super('game');
    this.sprites = new Map();
  }

  preload() {
    this.load.spritesheet('penguin', 'character/penguin.png', { frameWidth: 32, frameHeight: 32 });
  }

  create() {
    this.cameras.main.setBackgroundColor(WATER_COLOR);
    this.cameras.main.centerOn(0, 0);
    this.ice = this.add.graphics().setDepth(0);
    this.anims.create({
      key: 'drown',
      frames: this.anims.generateFrameNumbers('penguin', { start: 136, end: 143 }),
      frameRate: 12,
      repeat: 0,
    });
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
    this.ws = new WebSocket(`${scheme}://${location.host}/ws/game`);
    this.ws.onmessage = (event) => {
      const msg = JSON.parse(event.data);
      if (msg.type === 'WELCOME') {
        this.myId = msg.data.playerId;
        this.drawIce(msg.data.iceRadius);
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
      present.add(p.id);
      let sprite = this.sprites.get(p.id);
      if (!sprite) {
        sprite = this.add.sprite(p.x, p.y, 'penguin', 0).setScale(SPRITE_SCALE).setDepth(1);
        this.sprites.set(p.id, sprite);
      }
      if (!p.alive) {
        this.fall(sprite, p.x, p.y);
        continue;
      }
      sprite.setPosition(p.x, p.y);
      sprite.setAlpha(p.id === this.myId ? 1 : 0.7);
    }
    for (const [id, sprite] of this.sprites) {
      if (!present.has(id)) {
        sprite.destroy();
        this.sprites.delete(id);
      }
    }
  }

  fall(sprite, x, y) {
    if (sprite.falling) return;
    sprite.falling = true;
    sprite.setPosition(x, y).setAlpha(1);
    sprite.play('drown');
    sprite.once('animationcomplete', () => sprite.setVisible(false));
  }
}

new Phaser.Game({
  type: Phaser.AUTO,
  scale: { mode: Phaser.Scale.RESIZE, width: window.innerWidth, height: window.innerHeight },
  pixelArt: true,
  scene: GameScene,
});