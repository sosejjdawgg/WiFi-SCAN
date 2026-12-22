// Believer mode: draws what aura and dicyanin-goggle believers say you see.
// None of this comes from the optics; every effect is labelled on the page.
{
  'use strict';
  const Sim = window.Sim, ctl = Sim.ctl;
  const $ = id => document.getElementById(id);
  const fx = $('fx'), cx = fx.getContext('2d');

  Object.assign(ctl, { believer: false, aura: 1, rays: 0.6, shimmer: 0.5, palette: 0 });
  const opts = { entities: 2, orbs: 6, hud: true };

  // ---------- controls ----------
  const fmtPct = v => Math.round(v * 100) + '%';
  const sliders = {
    aura: [fmtPct, v => { ctl.aura = v; }],
    rays: [fmtPct, v => { ctl.rays = v; }],
    shimmer: [fmtPct, v => { ctl.shimmer = v; }],
    entities: [v => String(v), v => { opts.entities = v; }],
    orbs: [v => String(v), v => { opts.orbs = v; }],
  };
  for (const [id, [fmt, set]] of Object.entries(sliders)) {
    const el = $(id), out = $(id + 'V');
    const upd = () => { out.textContent = fmt(+el.value); set(+el.value); };
    el.addEventListener('input', upd); upd();
  }
  const PALETTES = ['Kilner blue-grey', 'Aura-photo rainbow', 'Mood colours'];
  $('palettes').innerHTML = PALETTES.map((p, i) => `<button type="button" id="pal${i}">${p}</button>`).join('');
  const setPal = i => { ctl.palette = i; PALETTES.forEach((_, j) => $('pal' + j).classList.toggle('on', i === j)); };
  PALETTES.forEach((_, i) => $('pal' + i).addEventListener('click', () => setPal(i)));
  setPal(0);
  $('hudBtn').addEventListener('click', () => { opts.hud = !opts.hud; $('hudBtn').classList.toggle('on', opts.hud); });

  function setMode(b) {
    ctl.believer = b;
    $('modeReal').classList.toggle('on', !b); $('modeBel').classList.toggle('on', b);
    $('modeReal').setAttribute('aria-pressed', String(!b)); $('modeBel').setAttribute('aria-pressed', String(b));
    $('belControls').hidden = !b; $('belBanner').hidden = !b;
    document.body.classList.toggle('believer', b);
    if (b) startSegmenter();
    if (!b) cx.clearRect(0, 0, fx.width, fx.height);
  }
  $('modeReal').addEventListener('click', () => setMode(false));
  $('modeBel').addEventListener('click', () => setMode(true));

  // ---------- person segmentation (vendored MediaPipe, optional) ----------
  const seg = Sim.seg;
  let segStarted = false, segFail = false, segger = null, lastSend = 0, lastTs = 0;
  function startSegmenter() {
    if (segStarted) return; segStarted = true;
    const s = document.createElement('script');
    s.src = 'vendor/mediapipe/vision_bundle.js';
    s.onload = async () => {
      try {
        const V = window.Vision;
        const files = await V.FilesetResolver.forVisionTasks(new URL('vendor/mediapipe/wasm', document.baseURI).href);
        segger = await V.ImageSegmenter.createFromOptions(files, {
          baseOptions: { modelAssetPath: new URL('vendor/mediapipe/selfie_segmenter.tflite', document.baseURI).href, delegate: 'CPU' },
          runningMode: 'VIDEO', outputCategoryMask: false, outputConfidenceMasks: true,
        });
        segStatus('Person finder loaded: the aura follows people in view.');
      } catch (e) { fail(e); }
    };
    s.onerror = fail;
    document.head.appendChild(s);
  }
  function fail(e) {
    segFail = true; seg.ready = false;
    if (e) console.warn('person finder:', e);
    segStatus('Person finder unavailable here, so the aura follows skin tones instead.');
  }
  function segStatus(t) { $('segNote').textContent = t; }
  function pumpSeg(now) {
    if (!segger || segFail || !ctl.believer || now - lastSend < 66) return;
    const src = Sim.source; if (!src) return;
    if (src.readyState !== undefined && src.readyState < 2) return;
    lastSend = now; lastTs = Math.max(lastTs + 1, Math.round(now));
    try {
      segger.segmentForVideo(src, lastTs, r => {
        const m = r.confidenceMasks && r.confidenceMasks[0]; if (!m) return;
        const f = m.getAsFloat32Array(), img = new ImageData(m.width, m.height), d = img.data;
        for (let i = 0; i < f.length; i++) { const v = f[i] * 255; d[i * 4] = v; d[i * 4 + 3] = 255; }
        seg.image = img; seg.fresh = true; seg.ready = true;
      });
    } catch (e) { fail(e); }
  }

  // ---------- entities, orbs, scanner HUD ----------
  const rnd = (a, b) => a + Math.random() * (b - a);
  const ents = [], orbs = [];
  const KINDS = ['shadow', 'hat', 'demon'];
  function spawnEnt() {
    const side = Math.random() < 0.5 ? rnd(0.04, 0.28) : rnd(0.72, 0.96);
    return { x: side, y: rnd(0.55, 0.7), h: rnd(0.55, 0.8), vx: rnd(-0.004, 0.004), a: 0, life: rnd(6, 14), t: 0,
      kind: KINDS[Math.floor(Math.random() * KINDS.length)], seed: Math.random() * 100 };
  }
  function spawnOrb() { return { x: rnd(0.05, 0.95), y: rnd(0.2, 1.05), r: rnd(0.008, 0.03), vy: rnd(-0.02, -0.006), ph: Math.random() * 6, a: 0 }; }

  function drawEnt(e, W, H, time) {
    const x = e.x * W, base = e.y * H + e.h * H * 0.5, h = e.h * H, w = h * 0.34;
    const flick = 0.75 + 0.25 * Math.sin(time * 9 + e.seed) * Math.sin(time * 2.3 + e.seed);
    cx.save();
    cx.globalAlpha = e.a * flick;
    cx.filter = `blur(${Math.max(2, h * 0.012)}px)`;
    const g = cx.createLinearGradient(0, base - h, 0, base);
    g.addColorStop(0, 'rgba(6,0,14,0.95)'); g.addColorStop(0.75, 'rgba(6,0,14,0.75)'); g.addColorStop(1, 'rgba(6,0,14,0)');
    cx.fillStyle = g;
    const top = base - h, sway = Math.sin(time * 0.8 + e.seed) * w * 0.05;
    cx.beginPath(); cx.ellipse(x + sway, top + h * 0.09, w * 0.21, h * 0.085, 0, 0, 7); cx.fill();
    cx.beginPath();
    cx.moveTo(x - w * 0.15 + sway, top + h * 0.16);
    cx.quadraticCurveTo(x - w * 0.55, top + h * 0.2, x - w * 0.5, top + h * 0.45);
    cx.lineTo(x - w * 0.28, base); cx.lineTo(x + w * 0.28, base);
    cx.lineTo(x + w * 0.5, top + h * 0.45);
    cx.quadraticCurveTo(x + w * 0.55, top + h * 0.2, x + w * 0.15 + sway, top + h * 0.16);
    cx.closePath(); cx.fill();
    if (e.kind === 'hat') { // the 'hat man' of shadow-people lore
      cx.beginPath(); cx.ellipse(x + sway, top + h * 0.035, w * 0.5, h * 0.018, 0, 0, 7); cx.fill();
      cx.fillRect(x + sway - w * 0.22, top - h * 0.06, w * 0.44, h * 0.1);
    }
    cx.filter = 'none';
    if (e.kind !== 'shadow') { // glowing eyes for the 'demon goggles' claims
      const ey = top + h * 0.085, col = e.kind === 'demon' ? '255,40,30' : '255,190,90';
      for (const s of [-1, 1]) {
        const ex = x + sway + s * w * 0.075;
        const rg = cx.createRadialGradient(ex, ey, 0, ex, ey, h * 0.018);
        rg.addColorStop(0, `rgba(${col},1)`); rg.addColorStop(1, `rgba(${col},0)`);
        cx.fillStyle = rg; cx.beginPath(); cx.arc(ex, ey, h * 0.018, 0, 7); cx.fill();
      }
    }
    cx.restore();
  }

  function drawOrb(o, W, H, time) {
    const x = o.x * W + Math.sin(time * 0.7 + o.ph) * W * 0.02, y = o.y * H, r = o.r * Math.min(W, H) * (1 + 0.15 * Math.sin(time * 3 + o.ph));
    const g = cx.createRadialGradient(x, y, 0, x, y, r);
    g.addColorStop(0, `rgba(235,245,255,${0.55 * o.a})`); g.addColorStop(0.55, `rgba(160,190,255,${0.22 * o.a})`); g.addColorStop(1, 'rgba(160,190,255,0)');
    cx.fillStyle = g; cx.beginPath(); cx.arc(x, y, r, 0, 7); cx.fill();
    cx.strokeStyle = `rgba(220,230,255,${0.25 * o.a})`; cx.lineWidth = 1; cx.beginPath(); cx.arc(x, y, r * 0.8, 0, 7); cx.stroke();
  }

  const AURA_WORDS = [['red', 'passion, survival'], ['orange', 'creativity'], ['yellow', 'intellect, optimism'], ['green', 'healing, growth'],
    ['blue', 'calm, communication'], ['indigo', 'intuition'], ['violet', 'spiritual awareness']];
  function drawHud(W, H, time, body) {
    const s = Math.max(11, Math.round(Math.min(W, H) / 44));
    cx.save();
    cx.font = `600 ${s}px ui-monospace, Menlo, Consolas, monospace`;
    cx.fillStyle = 'rgba(190,255,210,0.92)'; cx.shadowColor = 'rgba(0,255,140,0.7)'; cx.shadowBlur = s * 0.6;
    const found = body.area > 0.004;
    let aura;
    if (ctl.palette === 2) aura = AURA_WORDS[Math.floor(((0.5 + 0.5 * Math.sin(time * 0.07)) * 7) % 7)];
    else if (ctl.palette === 1) aura = ['rainbow', 'all chakras open'];
    else aura = ['blue-grey', 'healthy (Kilner)'];
    const lines = [
      `ASTRAL BAND LOCK  ${(452 + Math.sin(time * 0.5) * 3).toFixed(1)} nm`,
      `ETHERIC FIELD     ${found ? 'DETECTED' : 'NOT DETECTED'}`,
      found ? `AURA              ${aura[0].toUpperCase()} - ${aura[1]}` : 'SUBJECT           NONE IN VIEW',
      `ENTITIES IN FIELD ${ents.filter(e => e.a > 0.15).length}`,
      `ORBS              ${orbs.length}`,
    ];
    const pad = s * 0.9;
    lines.forEach((l, i) => cx.fillText(l, pad, H - pad - (lines.length - 1 - i) * s * 1.35));
    if (Math.floor(time * 1.5) % 2) { cx.fillStyle = '#ff3b3b'; cx.shadowColor = '#ff3b3b'; cx.beginPath(); cx.arc(W - pad - s * 2.6, pad + s * 0.5, s * 0.4, 0, 7); cx.fill(); cx.fillText('REC', W - pad - s * 2, pad + s * 0.9); }
    // reticle on the subject
    if (found) {
      const x = body.cx * W, y = (1 - body.cy) * H, r = Math.sqrt(body.area) * Math.min(W, H) * 0.9;
      cx.strokeStyle = 'rgba(190,255,210,0.7)'; cx.lineWidth = Math.max(1, s / 8);
      for (let k = 0; k < 4; k++) { const a = k * Math.PI / 2 + time * 0.3; cx.beginPath(); cx.arc(x, y, r, a, a + 0.6); cx.stroke(); }
    }
    cx.restore();
  }

  let lastT = 0;
  window.onBelieverFrame = (now, body, W, H) => {
    pumpSeg(now);
    if (!ctl.believer) return;
    if (fx.width !== W || fx.height !== H) { fx.width = W; fx.height = H; }
    const time = now / 1000, dt = Math.min(0.2, time - lastT || 0); lastT = time;
    cx.clearRect(0, 0, W, H);
    // shadow people: appear at the edge of vision, vanish if they drift to the centre
    while (ents.length < opts.entities) ents.push(spawnEnt());
    while (ents.length > opts.entities) ents.pop();
    ents.forEach((e, i) => {
      e.t += dt; e.x += e.vx * dt;
      const central = Math.abs(e.x - 0.5) < 0.16;
      const target = central || e.t > e.life ? 0 : 0.6;
      e.a += (target - e.a) * Math.min(1, dt * (central ? 4 : 0.8));
      if ((e.t > e.life || central) && e.a < 0.02) ents[i] = spawnEnt();
      drawEnt(e, W, H, time);
    });
    while (orbs.length < opts.orbs) orbs.push(spawnOrb());
    while (orbs.length > opts.orbs) orbs.pop();
    orbs.forEach((o, i) => {
      o.y += o.vy * dt; o.a = Math.min(1, o.a + dt * 0.5);
      if (o.y < -0.05) orbs[i] = spawnOrb();
      drawOrb(o, W, H, time);
    });
    if (opts.hud) drawHud(W, H, time, body);
  };

  // Snapshot includes the overlay.
  Sim.snapshot = () => {
    if (!ctl.believer) return Sim.canvas;
    const c = document.createElement('canvas'); c.width = Sim.canvas.width; c.height = Sim.canvas.height;
    const k = c.getContext('2d'); k.drawImage(Sim.canvas, 0, 0); k.drawImage(fx, 0, 0);
    return c;
  };

  if (location.hash === '#believer') setMode(true);
}
