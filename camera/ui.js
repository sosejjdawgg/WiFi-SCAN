// Controls, sources, chart and the Kilner routine.
{
  'use strict';
  const O = window.Optics, Sim = window.Sim;
  const $ = id => document.getElementById(id);
  const status = t => { $('status').textContent = t || ''; };

  const PRESETS = [
    { name: 'Light screen', od: 1.4, peak: 655.5, breadth: 0.8, fade: 0 },
    { name: 'Dark screen', od: 2.6, peak: 655.5, breadth: 1, fade: 0 },
    { name: 'Narrow bands, blue-green', od: 2.6, peak: 655.5, breadth: 0.3, fade: 0 },
    { name: 'Violet, band shifted bluer', od: 2, peak: 615, breadth: 1, fade: 0 },
    { name: 'Faded old screen', od: 2.6, peak: 655.5, breadth: 1, fade: 0.55 },
  ];
  const fmt = {
    od: v => (+v).toFixed(2), peak: v => (+v).toFixed(1) + ' nm', breadth: v => (+v).toFixed(2), fade: v => Math.round(v * 100) + '%',
    chroma: v => Math.round(v * 100) + '%', bright: v => Math.round(v * 100) + '%', tau: v => v + ' s',
    meso: v => Math.round(v * 100) + '%', local: v => Math.round(v * 100) + '%', localTau: v => v + ' s',
    edge: v => Math.round(v * 100) + '%', exp: v => (v >= 0 ? '+' : '') + (+v).toFixed(2) + ' EV',
    split: v => v > 0 ? Math.round(v * 100) + '%' : 'off',
  };
  const ids = Object.keys(fmt);
  const ctl = Sim.ctl;
  ctl.screenOn = true;

  function read() {
    for (const id of ids) $(id + 'V').textContent = fmt[id]($(id).value);
    Object.assign(ctl, {
      chroma: +$('chroma').value, bright: +$('bright').value, tau: +$('tau').value, meso: +$('meso').value,
      local: +$('local').value, localTau: +$('localTau').value, edge: +$('edge').value,
      exposure: Math.pow(2, +$('exp').value), split: +$('split').value,
    });
  }
  function screen() {
    const p = { od: +$('od').value, peak: +$('peak').value, breadth: +$('breadth').value, fade: +$('fade').value };
    const m = Sim.updateModel(p);
    drawChart(m.T);
    $('sLum').textContent = (m.Yw * 100).toFixed(m.Yw < 0.1 ? 1 : 0) + '%';
    $('sRod').textContent = '×' + m.purkinje.toFixed(1);
    const w = m.white, mx = Math.max(...w, 1e-6);
    const enc = v => Math.round(255 * Math.pow(Math.max(0, v) / mx, 1 / 2.2));
    $('swatch').style.background = `rgb(${w.map(enc).join(',')})`;
    // Describe the bands that pass (>30%) and the band that is blocked (<5%) in the visible range.
    const name = l => l < 450 ? 'violet' : l < 490 ? 'blue' : l < 520 ? 'cyan' : l < 565 ? 'green' : l < 590 ? 'yellow' : l < 625 ? 'orange' : 'red';
    const runs = test => { const r = []; O.WL.forEach((l, i) => { if (l < 400 || l > 700) return; if (test(m.T[i])) { const last = r[r.length - 1]; if (last && last[1] === l - 5) last[1] = l; else r.push([l, l]); } }); return r; };
    const say = ([a, b]) => `${a}–${b} nm (${name(a) === name(b) ? name(a) : name(a) + ' to ' + name(b)})`;
    const passes = runs(v => v > 0.3), blocks = runs(v => v < 0.05);
    $('finding').textContent = `With these settings the screen passes ${passes.map(say).join(' and ') || 'very little visible light'}` +
      (blocks.length ? ` and blocks ${blocks.map(say).join(' and ')}.` : '.') +
      ` Only ${(m.Yw * 100).toFixed(1)}% of the light your cones use gets through, while rods keep ${(m.rodT * 100).toFixed(0)}% of theirs, so in dim light the view leans on rod vision.`;
    PRESETS.forEach((q, i) => $('pre' + i).classList.toggle('on', ['od', 'peak', 'breadth', 'fade'].every(k => Math.abs(q[k] - p[k]) < 1e-6)));
  }

  $('presets').innerHTML = PRESETS.map((p, i) => `<button id="pre${i}" type="button">${p.name}</button>`).join('');
  PRESETS.forEach((p, i) => $('pre' + i).addEventListener('click', () => {
    for (const k of ['od', 'peak', 'breadth', 'fade']) $(k).value = p[k];
    read(); screen();
  }));
  for (const id of ids) $(id).addEventListener('input', () => { read(); if (['od', 'peak', 'breadth', 'fade'].includes(id)) screen(); });

  // ---------- chart ----------
  function drawChart(T) {
    const svg = $('chart'); const W = svg.clientWidth || 600, H = svg.clientHeight || 260;
    const pad = { l: 40, r: 10, t: 10, b: 28 };
    const x = l => pad.l + (l - 380) / 400 * (W - pad.l - pad.r);
    const y = v => H - pad.b - v * (H - pad.t - pad.b);
    const stops = O.WL.filter((_, i) => i % 4 === 0).map(l => `<stop offset="${((l - 380) / 400 * 100).toFixed(1)}%" stop-color="rgb(${O.wlColor(l).join(',')})"/>`).join('');
    const area = 'M' + x(380) + ',' + y(0) + O.WL.map((l, i) => `L${x(l).toFixed(1)},${y(T[i]).toFixed(1)}`).join('') + `L${x(780)},${y(0)}Z`;
    const line = (f, s) => `<path d="${O.WL.map((l, i) => (i ? 'L' : 'M') + x(l).toFixed(1) + ',' + y(f(l)).toFixed(1)).join('')}" fill="none" stroke="${s}" stroke-width="1.5" stroke-dasharray="5 4"/>`;
    const ticks = [400, 450, 500, 550, 600, 650, 700, 750].map(l => `<text x="${x(l)}" y="${H - 8}" text-anchor="middle" font-size="12" fill="currentColor">${l}</text>`).join('');
    const yt = [0, 0.5, 1].map(v => `<text x="${pad.l - 6}" y="${y(v) + 4}" text-anchor="end" font-size="12" fill="currentColor">${v * 100}%</text><line x1="${pad.l}" x2="${W - pad.r}" y1="${y(v)}" y2="${y(v)}" stroke="currentColor" stroke-opacity=".15"/>`).join('');
    svg.setAttribute('viewBox', `0 0 ${W} ${H}`);
    svg.innerHTML = `<defs><linearGradient id="sp" x1="${pad.l}" x2="${W - pad.r}" gradientUnits="userSpaceOnUse">${stops}</linearGradient></defs>${yt}
      <path d="${area}" fill="url(#sp)" opacity=".9"/>
      <path d="${area}" fill="none" stroke="currentColor" stroke-width="1.5"/>
      ${line(l => O.cmf(l)[1], 'var(--mute)')}${line(O.vScot, 'var(--acc)')}
      <text x="${x(556)}" y="${y(1) - 0}" font-size="12" fill="var(--mute)" text-anchor="middle" dy="12">cones</text>
      <text x="${x(490)}" y="${y(1)}" font-size="12" fill="var(--acc)" text-anchor="middle" dy="12">rods</text>
      ${ticks}<text x="${W - pad.r}" y="${H - 8}" text-anchor="end" font-size="12" fill="currentColor" dx="0" dy="-14">nm</text>`;
    svg.style.color = 'var(--ink)';
  }
  const chartRO = new ResizeObserver(() => drawChart(Sim.model.T)); chartRO.observe($('chart'));

  // ---------- sources ----------
  let stream = null, facing = 'environment', testTimer = null;
  const vid = $('vid');
  function stopStream() { if (stream) stream.getTracks().forEach(t => t.stop()); stream = null; }
  function stopTest() { if (testTimer) cancelAnimationFrame(testTimer); testTimer = null; }

  async function startCamera() {
    stopTest(); stopStream();
    status('Asking for the camera…');
    try {
      stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: facing, width: { ideal: 1280 }, height: { ideal: 720 } }, audio: false });
      vid.srcObject = stream; await vid.play();
      Sim.setSource(vid, facing === 'user');
      status('');
    } catch (e) {
      status('The camera is not available here (' + (e.name || 'blocked') + '). Inside an embedded preview the browser blocks it: open this page on its own, over https, or use a photo. Showing the test scene.');
      startTest(true);
    }
  }

  // Test scene: colour chart, spectrum strip and a figure that sways slowly
  // in front of a dark backdrop, so afterimages can be tried without a camera.
  const CHECKER = ['#735244', '#c29682', '#627a9d', '#576c43', '#8580b1', '#67bdaa', '#d67e2c', '#505ba6', '#c15a63', '#5e3c6c', '#9dbc40', '#e0a32e',
    '#383d96', '#469449', '#af363c', '#e7c71f', '#bb5695', '#0885a1', '#f3f3f2', '#c8c8c8', '#a0a0a0', '#7a7a79', '#555555', '#343434'];
  const tc = document.createElement('canvas'); tc.width = 960; tc.height = 720;
  function drawTest(t) {
    const c = tc.getContext('2d');
    c.fillStyle = '#d9d4c7'; c.fillRect(0, 0, 960, 720);
    c.fillStyle = '#121212'; c.fillRect(470, 40, 450, 640);
    const lamp = c.createRadialGradient(150, 110, 10, 150, 110, 260); lamp.addColorStop(0, '#fff8e8'); lamp.addColorStop(1, '#fff8e800');
    c.fillStyle = lamp; c.fillRect(0, 0, 470, 380);
    CHECKER.forEach((col, i) => { c.fillStyle = col; c.fillRect(40 + (i % 6) * 68, 330 + Math.floor(i / 6) * 68, 60, 60); });
    for (let i = 0; i < 400; i++) { c.fillStyle = `hsl(${270 - i * 0.68},100%,50%)`; c.fillRect(40 + i, 620, 1, 50); }
    const dx = Math.sin(t / 2600) * 70;
    c.save(); c.translate(695 + dx, 0);
    c.fillStyle = '#e0ac8a'; c.beginPath(); c.arc(0, 200, 62, 0, 7); c.fill();
    c.fillStyle = '#3a2a22'; c.beginPath(); c.arc(0, 180, 64, Math.PI, 0); c.fill();
    c.fillStyle = '#2f6db5'; c.beginPath(); c.moveTo(-120, 680); c.quadraticCurveTo(-120, 300, 0, 290); c.quadraticCurveTo(120, 300, 120, 680); c.fill();
    c.fillStyle = '#c9302c'; c.fillRect(-20, 300, 40, 200);
    c.restore();
    c.fillStyle = '#ffffff'; c.fillRect(40, 40, 120, 160); c.fillStyle = '#ffeb3b'; c.fillRect(180, 40, 120, 160); c.fillStyle = '#4caf50'; c.fillRect(320, 40, 120, 160);
  }
  function startTest(keepStatus) {
    stopStream(); stopTest();
    const loop = t => { drawTest(t); testTimer = requestAnimationFrame(loop); };
    loop(performance.now());
    Sim.setSource(tc, false);
    if (!keepStatus) status('');
  }

  $('cam').addEventListener('click', startCamera);
  $('flip').addEventListener('click', () => { facing = facing === 'environment' ? 'user' : 'environment'; startCamera(); });
  $('test').addEventListener('click', () => startTest());
  $('file').addEventListener('change', e => {
    const f = e.target.files[0]; if (!f) return;
    stopStream(); stopTest();
    const url = URL.createObjectURL(f);
    if (f.type.startsWith('video')) { vid.srcObject = null; vid.src = url; vid.play(); Sim.setSource(vid, false); }
    else { const img = new Image(); img.onload = () => Sim.setSource(img, false); img.src = url; }
    status('');
  });

  // ---------- screen on/off, Kilner routine ----------
  const setScreen = on => { ctl.screenOn = on; $('hold').classList.toggle('on', !on); };
  const hold = $('hold');
  hold.addEventListener('pointerdown', () => setScreen(false));
  for (const ev of ['pointerup', 'pointerleave', 'pointercancel']) hold.addEventListener(ev, () => setScreen(true));
  hold.addEventListener('keydown', e => { if (e.key === ' ' || e.key === 'Enter') { e.preventDefault(); setScreen(false); } });
  hold.addEventListener('keyup', () => setScreen(true));

  let routine = null;
  $('kilner').addEventListener('click', () => {
    if (routine) { clearInterval(routine); routine = null; setScreen(true); status(''); $('kilner').classList.remove('on'); return; }
    $('pre1').click(); setScreen(true); $('kilner').classList.add('on');
    let left = 30;
    status(`Look at a bright window or lamp through the dark screen: ${left} s`);
    routine = setInterval(() => {
      left--;
      if (left > 0) return status(`Look at a bright window or lamp through the dark screen: ${left} s`);
      if (left === 0) { setScreen(false); return status('Screen lifted. Now look at a person or object against a dark background. The yellow tint and any outlines are your eyes recovering.'); }
      if (left < -20) { clearInterval(routine); routine = null; setScreen(true); status(''); $('kilner').classList.remove('on'); }
    }, 1000);
  });

  // ---------- HUD ----------
  window.onSimFrame = eye => {
    $('hudText').textContent = ctl.screenOn ? 'Screen on' : 'Screen lifted';
    const g = eye.gains, m = Math.max(...g);
    $('hudEye').style.background = `rgb(${g.map(v => Math.round(255 * v / m)).join(',')})`;
  };

  // ---------- snapshot ----------
  // Inside the Claude artifact viewer, files are saved through its downloads
  // capability; on a normal web host the plain download link works.
  let dl = null, snapBlob = null;
  window.claude?.use?.('downloads').then(d => { dl = d; }).catch(() => {});
  // Inside the Android app, the native bridge saves to Pictures/Dicyanin.
  if (window.DicyaninApp) dl = { save: ({ data }) => new Promise(res => {
    const r = new FileReader();
    r.onload = () => { window.DicyaninApp.savePng(String(r.result).split(',')[1]); res(); };
    r.readAsDataURL(data);
  }) };
  $('dlgSave').addEventListener('click', e => {
    if (!dl || !snapBlob) return;
    e.preventDefault();
    dl.save({ filename: 'dicyanin-view.png', data: snapBlob }).catch(() => {});
  });
  $('snap').addEventListener('click', () => {
    (Sim.snapshot ? Sim.snapshot() : Sim.canvas).toBlob(b => {
      if (!b) return;
      snapBlob = b;
      const url = URL.createObjectURL(b);
      $('dlgImg').src = url; $('dlgSave').href = url;
      $('dlg').showModal();
    }, 'image/png');
  });
  $('dlgClose').addEventListener('click', () => $('dlg').close());

  read(); screen(); startTest();
  const hello = 'Showing a test scene. Press "Use camera" to point it at the world.';
  status(hello); setTimeout(() => { if ($('status').textContent === hello) status(''); }, 7000);
}
