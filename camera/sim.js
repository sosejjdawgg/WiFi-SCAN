// WebGL2 renderer: camera/image -> dicyanin screen view, with eye adaptation.
{
  'use strict';
  const O = window.Optics;
  const $ = id => document.getElementById(id);
  const canvas = $('view');
  const gl = canvas.getContext('webgl2', { preserveDrawingBuffer: true, premultipliedAlpha: false });

  const VS = `#version 300 es
  in vec2 p; out vec2 uv;
  void main(){ uv = p*0.5+0.5; gl_Position = vec4(p,0.,1.); }`;

  const LIN = `
  vec3 toLin(vec3 c){ return mix(c/12.92, pow((c+0.055)/1.055, vec3(2.4)), step(0.04045, c)); }
  vec3 toSrgb(vec3 c){ c = clamp(c,0.,1.); return mix(c*12.92, 1.055*pow(c, vec3(1./2.4))-0.055, step(0.0031308, c)); }`;

  // Pass 1: spectral screen + global (whole-eye) adaptation + rod blend.
  const FS_FILTER = `#version 300 es
  precision highp float; in vec2 uv; out vec4 o;
  uniform sampler2D src; uniform mat3 M; uniform vec3 rod; uniform float meso, gain;
  uniform vec2 srcScale, srcOff; uniform float mirror;
  ${LIN}
  void main(){
    vec2 t = vec2(mirror > .5 ? 1.-uv.x : uv.x, 1.-uv.y) * srcScale + srcOff;
    vec3 c = toLin(texture(src, t).rgb);
    vec3 f = M * c * gain;
    float r = dot(rod, c) * gain;
    f = mix(f, vec3(max(r,0.)) * vec3(0.84, 0.9, 1.0), meso);
    o = vec4(toSrgb(f), 1.);
  }`;

  // Pass 2: slowly-updating local adaptation state (low resolution).
  const FS_ADAPT = `#version 300 es
  precision highp float; in vec2 uv; out vec4 o;
  uniform sampler2D cur, prev; uniform float a;
  ${LIN}
  void main(){
    vec3 c = toLin(texture(cur, uv).rgb), s = toLin(texture(prev, uv).rgb);
    o = vec4(toSrgb(mix(s, c, a)), 1.);
  }`;

  // Pass 2b (believer mode): where are the people? Uses the segmentation
  // model when it has loaded, otherwise skin colour plus motion. Smoothed in time.
  const FS_MASK = `#version 300 es
  precision highp float; in vec2 uv; out vec4 o;
  uniform sampler2D src, filt, state, prevMask, seg; uniform float hasSeg, k;
  uniform vec2 srcScale, srcOff; uniform float mirror;
  ${LIN}
  void main(){
    vec2 t = vec2(mirror > .5 ? 1.-uv.x : uv.x, 1.-uv.y) * srcScale + srcOff;
    float m;
    if (hasSeg > .5) m = texture(seg, t).r;
    else {
      vec3 c = texture(src, t).rgb * 255.;
      float cb = 128. - .168736*c.r - .331264*c.g + .5*c.b;
      float cr = 128. + .5*c.r - .418688*c.g - .081312*c.b;
      float skin = step(77., cb) * step(cb, 127.) * step(133., cr) * step(cr, 173.) * step(60., c.r);
      m = skin;
    }
    float p = texture(prevMask, uv).r;
    o = vec4(vec3(mix(p, m, k)), 1.);
  }`;

  // Pass 3: local afterimage, edge contrast, split view, output.
  const FS_SHOW = `#version 300 es
  precision highp float; in vec2 uv; out vec4 o;
  uniform sampler2D filt, state, src, mask; uniform float local, edge, split;
  uniform vec2 px, srcScale, srcOff; uniform float mirror;
  uniform float bel, aura, rays, shimmer, time, scale, palette; uniform vec2 centre, aspect;
  ${LIN}
  float h1(float n){ return fract(sin(n) * 43758.5453); }
  float h2(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
  float vn(vec2 p){ vec2 i = floor(p), f = fract(p); f = f*f*(3.-2.*f);
    return mix(mix(h2(i), h2(i+vec2(1,0)), f.x), mix(h2(i+vec2(0,1)), h2(i+vec2(1,1)), f.x), f.y); }
  float ring(vec2 p, float r){ float a = 0.;
    for (int i = 0; i < 8; i++) { float an = float(i) * .7854 + r * 40.; a += texture(mask, p + vec2(cos(an), sin(an)) * r / aspect).r; }
    return a / 8.; }
  vec3 hue(float h){ return clamp(abs(mod(h*6. + vec3(0,4,2), 6.) - 3.) - 1., 0., 1.); }
  vec3 screen(vec3 a, vec3 b){ return 1. - (1. - a) * (1. - b); }
  void main(){
    vec2 q = uv;
    float m0 = 0., mS = 0., mM = 0., mL = 0., mU = 0.;
    if (bel > .5) {
      // Shimmer of the 'astral' air near the body.
      float near = ring(uv, .12 * scale);
      q += shimmer * near * .006 * vec2(vn(uv*40. + time*1.3) - .5, vn(uv*40. - time*1.1) - .5);
      m0 = texture(mask, q).r; mS = ring(q, .012 * scale); mM = ring(q, .06 * scale);
      mL = ring(q, .17 * scale); mU = ring(q, .32 * scale);
    }
    vec3 f = toLin(texture(filt, q).rgb);
    if (uv.x < split) {
      vec2 t = vec2(mirror > .5 ? 1.-uv.x : uv.x, 1.-uv.y) * srcScale + srcOff;
      o = texture(src, t); return;
    }
    if (edge > 0.) {
      vec3 b = vec3(0.);
      for (int i = 0; i < 12; i++) {
        float an = float(i) * 0.5236;
        b += toLin(texture(filt, uv + vec2(cos(an), sin(an)) * px * 7.).rgb);
      }
      b /= 12.;
      f = max(f + edge * 1.6 * (f - b), 0.);
    }
    if (local > 0.) {
      vec3 s = toLin(texture(state, uv).rgb);
      f *= clamp(pow((vec3(0.12) + 0.03) / (s + 0.03), vec3(local)), 0.15, 6.);
    }
    if (bel > .5) {
      vec2 d = (q - centre) * aspect; float an = atan(d.y, d.x); float r = length(d);
      // Colours: 0 Kilner blue-grey, 1 aura-photo rainbow, 2 slowly changing mood.
      vec3 cIn = vec3(.62, .72, .95), cOut = vec3(.45, .52, .78);
      if (palette > .5 && palette < 1.5) { cIn = hue(an / 6.2832 + .5 + time*.02); cOut = hue(an / 6.2832 + .62 + time*.02); }
      if (palette > 1.5) { float hh = .5 + .5 * sin(time * .07); cIn = hue(hh); cOut = hue(hh + .08); }
      float outside = 1. - smoothstep(.35, .6, m0);
      // Etheric double: a thin dark band hugging the skin, finely striated.
      float eth = smoothstep(.12, .45, mS) * outside;
      float ethLines = .75 + .25 * sin(an * 900.);
      f *= 1. - .7 * aura * eth * ethLines;
      // Inner aura: granular, with fine striae at right angles to the body.
      float inner = clamp(mM * 1.7 - m0 * 1.2, 0., 1.) * outside * (1. - eth * .6);
      float striae = .55 + .45 * sin(an * 260. + vn(vec2(an * 30., time * .6)) * 6.);
      float grain = .6 + .8 * h2(floor(q / px / 2.) + floor(time * 12.));
      f = screen(f, cIn * inner * striae * grain * .75 * aura);
      // Outer aura: a soft haze that slowly breathes; ultra-outer: a faint veil.
      float breathe = .8 + .2 * sin(time * 1.2 + vn(vec2(an * 2., time * .2)) * 4.);
      float outer = clamp(mL * 1.6 - mM * .7, 0., 1.) * outside;
      f = screen(f, cOut * outer * .55 * breathe * aura);
      f = screen(f, cOut * clamp(mU * 1.4 - mL * .5, 0., 1.) * outside * .18 * aura);
      // Rays streaming out from the body (Kilner's rays, popular 'energy beams').
      float beam = pow(vn(vec2(an * 9., time * .35)), 5.) * 3.;
      float reach = clamp(mU * 2.2 - m0 * 2., 0., 1.) * outside;
      f = screen(f, mix(cIn, vec3(1.), .4) * beam * reach * rays * (.7 + .3 * sin(time * 7. + an * 40.)));
      // A violet cast and film grain over everything, the 'astral plane' look.
      f = mix(f, f * vec3(.95, .85, 1.15), .35 * aura);
      f += (h2(uv / px + time) - .5) * .02;
      float vig = smoothstep(1.1, .35, length((uv - .5) * aspect / max(aspect.x, aspect.y)));
      f *= mix(.55, 1., vig);
    }
    o = vec4(toSrgb(f), 1.);
    if (split > 0. && abs(uv.x - split) < px.x * 1.5) o = vec4(1.);
  }`;

  function prog(fs) {
    const p = gl.createProgram();
    for (const [type, src] of [[gl.VERTEX_SHADER, VS], [gl.FRAGMENT_SHADER, fs]]) {
      const s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s);
      if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s));
      gl.attachShader(p, s);
    }
    gl.bindAttribLocation(p, 0, 'p'); gl.linkProgram(p);
    const u = {}; const n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS);
    for (let i = 0; i < n; i++) { const nm = gl.getActiveUniform(p, i).name; u[nm] = gl.getUniformLocation(p, nm); }
    return { p, u };
  }

  function tex(w, h) {
    const t = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, t);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, w, h, 0, gl.RGBA, gl.UNSIGNED_BYTE, null);
    for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR],
      [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, k, v);
    const fb = gl.createFramebuffer(); gl.bindFramebuffer(gl.FRAMEBUFFER, fb);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, t, 0);
    return { t, fb, w, h };
  }

  if (!gl) { $('status').textContent = 'This browser has no WebGL2, which the simulator needs.'; throw new Error('no webgl2'); }

  const P1 = prog(FS_FILTER), P2 = prog(FS_ADAPT), P3 = prog(FS_SHOW), PM = prog(FS_MASK);
  const segTex = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, segTex);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
  const quad = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, quad);
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
  gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);

  const srcTex = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, srcTex);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);

  let F = null, S = [null, null], MK = [null, null], ping = 0, mping = 0, size = [0, 0];
  const MW = 128; // mask width; height follows the aspect ratio
  function resize(w, h) {
    if (w === size[0] && h === size[1]) return;
    size = [w, h]; canvas.width = w; canvas.height = h;
    F = tex(w, h);
    const sw = Math.max(8, Math.round(w / 10)), sh = Math.max(8, Math.round(h / 10));
    S = [tex(sw, sh), tex(sw, sh)];
    for (const s of S) { gl.bindFramebuffer(gl.FRAMEBUFFER, s.fb); gl.clearColor(0.38, 0.38, 0.38, 1); gl.clear(gl.COLOR_BUFFER_BIT); }
    const mh = Math.max(8, Math.round(MW * h / w));
    MK = [tex(MW, mh), tex(MW, mh)];
    for (const t of MK) { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.clearColor(0, 0, 0, 1); gl.clear(gl.COLOR_BUFFER_BIT); }
  }

  // ---------- state ----------
  const ctl = {}; // live control values, filled by the UI
  const eye = { gains: [1, 1, 1], gain: 1 }; // current adaptation of the viewer
  let model = O.model({ od: 2.5 });
  let source = null, mirror = false, last = performance.now(), frameNo = 0;
  const body = { area: 0, cx: 0.5, cy: 0.5 }; // from the person mask, in screen uv
  const seg = { ready: false, image: null, fresh: false }; // filled by believer.js

  function setSource(el, isMirror) { source = el; mirror = !!isMirror; }

  function updateModel(p) { model = O.model(p); return model; }

  // Target adaptation for whatever the eye is currently looking through.
  function targets() {
    const on = ctl.screenOn;
    const white = on ? model.white : [0.92, 0.92, 0.92];
    const Yw = on ? model.Yw : 0.92;
    const g = O.adaptGains(white, ctl.chroma);
    // Brightness adaptation: open up until adapted white approaches display white.
    const seen = O.mv(O.adaptMatrix(g), white);
    const level = Math.max(0.6 * Math.max(...seen), Yw, 1e-3);
    const gain = Math.pow(0.9 / level, ctl.bright);
    return { g, gain };
  }

  function frame(now) {
    requestAnimationFrame(frame);
    const dt = Math.min(0.25, (now - last) / 1000); last = now;
    if (!source) return;
    const sw = source.videoWidth || source.naturalWidth || source.width;
    const sh = source.videoHeight || source.naturalHeight || source.height;
    if (!sw || !sh || (source.readyState !== undefined && source.readyState < 2)) return;

    // Fit the output to the viewer box, crop source to cover it.
    const box = canvas.parentElement.getBoundingClientRect();
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    let W = Math.round(box.width * dpr), H = Math.round(box.height * dpr);
    const cap = 1600 / Math.max(W, H); if (cap < 1) { W = Math.round(W * cap); H = Math.round(H * cap); }
    resize(W, H);
    const ar = W / H, sar = sw / sh;
    const scale = ar > sar ? [1, sar / ar] : [ar / sar, 1];
    const off = [(1 - scale[0]) / 2, (1 - scale[1]) / 2];

    // Eye adaptation follows its target with a first-order lag.
    const tg = targets();
    const k = 1 - Math.exp(-dt / Math.max(0.05, ctl.tau));
    eye.gains = eye.gains.map((v, i) => v + (tg.g[i] - v) * k);
    eye.gain += (tg.gain - eye.gain) * k;
    if (ctl.instant) { eye.gains = tg.g; eye.gain = tg.gain; }

    const A = O.adaptMatrix(eye.gains);
    const M = ctl.screenOn ? O.mul(A, model.F) : A.map(r => r.map(v => v * 0.92));
    const rod = ctl.screenOn ? model.rod : [0.2126, 0.7152, 0.0722].map(v => v * 0.92 * 1.0);

    gl.bindTexture(gl.TEXTURE_2D, srcTex);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, source);

    // pass 1
    gl.useProgram(P1.p); gl.bindFramebuffer(gl.FRAMEBUFFER, F.fb); gl.viewport(0, 0, W, H);
    gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, srcTex); gl.uniform1i(P1.u.src, 0);
    gl.uniformMatrix3fv(P1.u.M, true, M.flat());
    gl.uniform3fv(P1.u.rod, rod);
    gl.uniform1f(P1.u.meso, ctl.meso); gl.uniform1f(P1.u.gain, eye.gain * ctl.exposure);
    gl.uniform2fv(P1.u.srcScale, scale); gl.uniform2fv(P1.u.srcOff, off); gl.uniform1f(P1.u.mirror, mirror ? 1 : 0);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);

    // pass 2
    const a = 1 - Math.exp(-dt / Math.max(0.1, ctl.localTau));
    const from = S[ping], to = S[1 - ping]; ping = 1 - ping;
    gl.useProgram(P2.p); gl.bindFramebuffer(gl.FRAMEBUFFER, to.fb); gl.viewport(0, 0, to.w, to.h);
    gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, F.t); gl.uniform1i(P2.u.cur, 0);
    gl.activeTexture(gl.TEXTURE1); gl.bindTexture(gl.TEXTURE_2D, from.t); gl.uniform1i(P2.u.prev, 1);
    gl.uniform1f(P2.u.a, a);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);

    // pass 2b: person mask (believer mode only)
    const bel = !!ctl.believer;
    const mOut = MK[1 - mping];
    if (bel) {
      const hasSeg = !!(seg.ready && seg.image);
      if (hasSeg && seg.fresh) {
        gl.bindTexture(gl.TEXTURE_2D, segTex);
        gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, seg.image);
        seg.fresh = false;
      }
      const mIn = MK[mping]; mping = 1 - mping;
      gl.useProgram(PM.p); gl.bindFramebuffer(gl.FRAMEBUFFER, mOut.fb); gl.viewport(0, 0, mOut.w, mOut.h);
      const units = [['src', srcTex], ['filt', F.t], ['state', to.t], ['prevMask', mIn.t], ['seg', segTex]];
      units.forEach(([n, t], i) => { gl.activeTexture(gl.TEXTURE0 + i); gl.bindTexture(gl.TEXTURE_2D, t); gl.uniform1i(PM.u[n], i); });
      gl.uniform1f(PM.u.hasSeg, hasSeg ? 1 : 0); gl.uniform1f(PM.u.k, 1 - Math.exp(-dt / 0.12));
      gl.uniform2fv(PM.u.srcScale, scale); gl.uniform2fv(PM.u.srcOff, off); gl.uniform1f(PM.u.mirror, mirror ? 1 : 0);
      gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
      // Read the small mask back a few times a second for the body's centre and size.
      if ((frameNo++ % 6) === 0) {
        const buf = new Uint8Array(mOut.w * mOut.h * 4);
        gl.readPixels(0, 0, mOut.w, mOut.h, gl.RGBA, gl.UNSIGNED_BYTE, buf);
        let sum = 0, sx = 0, sy = 0;
        for (let y = 0; y < mOut.h; y++) for (let x = 0; x < mOut.w; x++) {
          const v = buf[(y * mOut.w + x) * 4] / 255; if (v < 0.3) continue;
          sum += v; sx += v * x; sy += v * y;
        }
        const area = sum / (mOut.w * mOut.h);
        body.area += (area - body.area) * 0.5;
        if (sum > 0) { body.cx += ((sx / sum + 0.5) / mOut.w - body.cx) * 0.5; body.cy += ((sy / sum + 0.5) / mOut.h - body.cy) * 0.5; }
      }
    }

    // pass 3
    gl.useProgram(P3.p); gl.bindFramebuffer(gl.FRAMEBUFFER, null); gl.viewport(0, 0, W, H);
    gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, F.t); gl.uniform1i(P3.u.filt, 0);
    gl.activeTexture(gl.TEXTURE1); gl.bindTexture(gl.TEXTURE_2D, to.t); gl.uniform1i(P3.u.state, 1);
    gl.activeTexture(gl.TEXTURE2); gl.bindTexture(gl.TEXTURE_2D, srcTex); gl.uniform1i(P3.u.src, 2);
    gl.activeTexture(gl.TEXTURE3); gl.bindTexture(gl.TEXTURE_2D, mOut.t); gl.uniform1i(P3.u.mask, 3);
    const asp = W > H ? [W / H, 1] : [1, H / W];
    gl.uniform1f(P3.u.bel, bel ? 1 : 0); gl.uniform1f(P3.u.aura, ctl.aura ?? 1); gl.uniform1f(P3.u.rays, ctl.rays ?? 0.6);
    gl.uniform1f(P3.u.shimmer, ctl.shimmer ?? 0.5); gl.uniform1f(P3.u.time, now / 1000); gl.uniform1f(P3.u.palette, ctl.palette ?? 0);
    gl.uniform1f(P3.u.scale, Math.min(1.6, Math.max(0.45, Math.sqrt(body.area) * 2.2)));
    gl.uniform2f(P3.u.centre, body.cx, body.cy); gl.uniform2fv(P3.u.aspect, asp);
    gl.uniform1f(P3.u.local, ctl.local); gl.uniform1f(P3.u.edge, ctl.edge); gl.uniform1f(P3.u.split, ctl.split);
    gl.uniform2f(P3.u.px, 1 / W, 1 / H);
    gl.uniform2fv(P3.u.srcScale, scale); gl.uniform2fv(P3.u.srcOff, off); gl.uniform1f(P3.u.mirror, mirror ? 1 : 0);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);

    if (window.onSimFrame) window.onSimFrame(eye, tg);
    if (window.onBelieverFrame) window.onBelieverFrame(now, body, W, H);
  }
  requestAnimationFrame(frame);

  window.Sim = { ctl, eye, setSource, updateModel, get model() { return model; }, canvas, seg, body, get source() { return source; }, get mirror() { return mirror; } };
}
