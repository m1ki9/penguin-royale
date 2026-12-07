const TICK_MS = 50;
const SPRITE_SCALE = 2;

class GameScene extends Phaser.Scene {
  constructor() {
    super('game');
    this.sprites = new Map();
  }

  preload() {
    this.load.spritesheet('penguin', 'character/penguin.png', { frameWidth: 32, frameHeight: 32 });
  }

  create() {
    this.cameras.main.setBackgroundColor('#bfe6f5');
    this.cameras.main.centerOn(0, 0);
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
      if (msg.type === 'WELCOME') this.myId = msg.data.playerId;
      if (msg.type === 'STATE') this.render(msg.data.players);
    };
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
    const alive = new Set();
    for (const p of players) {
      alive.add(p.id);
      let sprite = this.sprites.get(p.id);
      if (!sprite) {
        sprite = this.add.sprite(p.x, p.y, 'penguin', 0).setScale(SPRITE_SCALE);
        this.sprites.set(p.id, sprite);
      }
      sprite.setPosition(p.x, p.y);
      sprite.setAlpha(p.id === this.myId ? 1 : 0.7);
    }
    for (const [id, sprite] of this.sprites) {
      if (!alive.has(id)) {
        sprite.destroy();
        this.sprites.delete(id);
      }
    }
  }
}

new Phaser.Game({
  type: Phaser.AUTO,
  scale: { mode: Phaser.Scale.RESIZE, width: window.innerWidth, height: window.innerHeight },
  pixelArt: true,
  scene: GameScene,
});
