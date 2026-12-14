const audio = (() => {
  let ctx = null;
  let master = null;
  let muted = false;
  let unlocked = false;
  try {
    muted = localStorage.getItem('penguinMuted') === '1';
  } catch {
    // storage blocked: start with sound on
  }

  function ac() {
    if (!unlocked) return null;
    if (!ctx) {
      const AC = window.AudioContext || window.webkitAudioContext;
      if (!AC) return null;
      ctx = new AC();
      master = ctx.createGain();
      master.gain.value = muted ? 0 : 0.5;
      master.connect(ctx.destination);
    }
    if (ctx.state === 'suspended') ctx.resume();
    return ctx;
  }

  function noise(c, dur) {
    const buf = c.createBuffer(1, Math.max(1, Math.floor(c.sampleRate * dur)), c.sampleRate);
    const d = buf.getChannelData(0);
    for (let i = 0; i < d.length; i++) d[i] = Math.random() * 2 - 1;
    const src = c.createBufferSource();
    src.buffer = buf;
    return src;
  }

  function tone(freq, dur, { type = 'square', vol = 0.25, slideTo = null, delay = 0 } = {}) {
    const c = ac();
    if (!c) return;
    const t = c.currentTime + delay;
    const o = c.createOscillator();
    const g = c.createGain();
    o.type = type;
    o.frequency.setValueAtTime(freq, t);
    if (slideTo) o.frequency.exponentialRampToValueAtTime(slideTo, t + dur);
    g.gain.setValueAtTime(vol, t);
    g.gain.exponentialRampToValueAtTime(0.001, t + dur);
    o.connect(g).connect(master);
    o.start(t);
    o.stop(t + dur + 0.02);
  }

  function burst(dur, { type = 'lowpass', from = 2000, to = 300, vol = 0.4 } = {}) {
    const c = ac();
    if (!c) return;
    const t = c.currentTime;
    const n = noise(c, dur);
    const f = c.createBiquadFilter();
    const g = c.createGain();
    f.type = type;
    f.frequency.setValueAtTime(from, t);
    f.frequency.exponentialRampToValueAtTime(to, t + dur);
    g.gain.setValueAtTime(vol, t);
    g.gain.exponentialRampToValueAtTime(0.001, t + dur);
    n.connect(f).connect(g).connect(master);
    n.start(t);
  }

  const sfx = {
    hit(power = 100) {
      const v = Math.min(1, power / 250);
      tone(140, 0.12, { type: 'triangle', vol: 0.25 + 0.3 * v, slideTo: 50 });
      burst(0.08, { from: 3000, to: 500, vol: 0.2 + 0.25 * v });
    },
    dash() {
      burst(0.25, { from: 3000, to: 600, vol: 0.3 });
      tone(300, 0.2, { type: 'sawtooth', vol: 0.12, slideTo: 900 });
    },
    crack() {
      burst(0.5, { type: 'bandpass', from: 4000, to: 800, vol: 0.35 });
      tone(900, 0.15, { type: 'sawtooth', vol: 0.08, slideTo: 200 });
    },
    hole() {
      burst(0.35, { from: 1200, to: 150, vol: 0.45 });
      tone(120, 0.3, { type: 'sine', vol: 0.3, slideTo: 40 });
    },
    shrinkWarn() {
      tone(440, 0.18, { vol: 0.15 });
      tone(330, 0.18, { vol: 0.15, delay: 0.2 });
    },
    shrink() {
      burst(0.9, { from: 900, to: 60, vol: 0.6 });
      tone(70, 0.8, { type: 'sawtooth', vol: 0.25, slideTo: 30 });
    },
    splash() {
      burst(0.6, { from: 2500, to: 200, vol: 0.5 });
      tone(500, 0.25, { type: 'sine', vol: 0.2, slideTo: 120 });
    },
    beep() {
      tone(520, 0.15, { vol: 0.25 });
    },
    go() {
      tone(880, 0.35, { vol: 0.3 });
      tone(1320, 0.35, { vol: 0.2, delay: 0.05 });
    },
    win() {
      [523, 659, 784, 1047].forEach((f, i) => tone(f, 0.22, { type: 'square', vol: 0.22, delay: i * 0.14 }));
    },
    lose() {
      [392, 330, 262].forEach((f, i) => tone(f, 0.25, { type: 'triangle', vol: 0.3, delay: i * 0.18 }));
    },
  };

  return {
    sfx,
    unlock() {
      unlocked = true;
      ac();
    },
    isMuted: () => muted,
    setMuted(m) {
      muted = m;
      try {
        localStorage.setItem('penguinMuted', m ? '1' : '0');
      } catch {
        // ignore
      }
      if (master) master.gain.value = m ? 0 : 0.5;
    },
  };
})();

const sfx = audio.sfx;