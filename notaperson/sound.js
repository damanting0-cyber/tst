let ac, out, on = true, rainG;
const noise = () => { const b = ac.createBuffer(1, ac.sampleRate * 2, ac.sampleRate), d = b.getChannelData(0); for (let i = 0; i < d.length; i++) d[i] = Math.random() * 2 - 1; const s = ac.createBufferSource(); s.buffer = b; s.loop = true; return s; };
export function wake() {
  if (ac) { ac.resume(); return; }
  const C = window.AudioContext || window.webkitAudioContext; if (!C) return;
  try { ac = new C(); } catch { return; }
  out = ac.createGain(); out.gain.value = on ? .7 : 0; out.connect(ac.destination);
  const n = noise(), f = ac.createBiquadFilter(); f.type = 'bandpass'; f.frequency.value = 2600; f.Q.value = .4; rainG = ac.createGain(); rainG.gain.value = .05; n.connect(f).connect(rainG).connect(out); n.start();
}
export function mute(v) { on = !v; if (out) out.gain.value = on ? .7 : 0; }
function tone(f, d, v = .2, type = 'sine', to = f, at = 0) { if (!ac) return; const t = ac.currentTime + at, o = ac.createOscillator(), g = ac.createGain(); o.type = type; o.frequency.setValueAtTime(f, t); o.frequency.exponentialRampToValueAtTime(to, t + d); g.gain.setValueAtTime(v, t); g.gain.exponentialRampToValueAtTime(.001, t + d); o.connect(g).connect(out); o.start(t); o.stop(t + d); }
function burst(d, v, f0, f1, atk = .01) { if (!ac) return; const t = ac.currentTime, n = noise(), f = ac.createBiquadFilter(), g = ac.createGain(); f.type = 'lowpass'; f.frequency.setValueAtTime(f0, t); f.frequency.exponentialRampToValueAtTime(f1, t + d); g.gain.setValueAtTime(.001, t); g.gain.exponentialRampToValueAtTime(v, t + atk); g.gain.exponentialRampToValueAtTime(.001, t + d); n.connect(f).connect(g).connect(out); n.start(t); n.stop(t + d); }
export const sfx = {
  toss() { burst(.55, .45, 900, 3200, .3); },
  sneeze(pan, v) { // 훅 들이마시고 에취. pan: -1 왼쪽 ~ 1 오른쪽
    if (!ac) return; const master = out, p = ac.createStereoPanner ? ac.createStereoPanner() : ac.createGain(); if (p.pan) p.pan.value = pan; p.connect(master); out = p;
    tone(420, .28, .12 * v, 'triangle', 760); tone(900, .22, .4 * v, 'sawtooth', 260, .34); out = master;
    setTimeout(() => { out = p; burst(.32, .9 * v, 6000, 700); out = master; }, 340);
  },
  bell() { tone(1047, 1.4, .22); tone(1319, 1.6, .18, 'sine', 1319, .22); tone(2093, .8, .05); },
  rumble() { burst(2.4, .6, 130, 60, 1); }, crack() { burst(1.8, .9, 5000, 80); },
  jab() { burst(.16, .5, 3000, 500); }, scream() { tone(620, .5, .16, 'triangle', 1150); tone(1150, .4, .1, 'triangle', 500, .3); },
  done() { tone(660, .12, .2); tone(990, .25, .2, 'sine', 990, .1); }, tick() { tone(520, .1, .2, 'square', 500); }, splash() { burst(.3, .3, 2400, 600); },
  chat() { tone(880, .07, .12); tone(1175, .1, .1, 'sine', 1175, .07); },
  bus() { tone(196, .9, .12, 'sawtooth', 190); tone(247, .9, .1, 'sawtooth', 240); },
  win() { [523, 659, 784, 1047].forEach((f, i) => tone(f, .3, .18, 'triangle', f, i * .12)); }, lose() { [440, 392, 330].forEach((f, i) => tone(f, .4, .18, 'triangle', f * .97, i * .2)); },
};
