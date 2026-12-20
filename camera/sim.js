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

  // Pass 3: local afterimage, edge contrast, split view, output.
  const FS_SHOW = `#version 300 es
  precision highp float; in vec2 uv; out vec4 o;
  uniform sampler2D filt, state, src; uniform float local, edge, split;
  uniform vec2 px, srcScale, srcOff; uniform float mirror;
  ${LIN}
  void main(){
    vec3 f = toLin(texture(filt, uv).rgb);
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

  const P1 = prog(FS_FILTER), P2 = prog(FS_ADAPT), P3 = prog(FS_SHOW);
  const quad = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, quad);
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
  gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);

  const srcTex = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, srcTex);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);

  let F = null, S = [null, null], ping = 0, size = [0, 0];
  function resize(w, h) {
    if (w === size[0] && h === size[1]) return;
    size = [w, h]; canvas.width = w; canvas.height = h;
    F = tex(w, h);
    const sw = Math.max(8, Math.round(w / 10)), sh = Math.max(8, Math.round(h / 10));
    S = [tex(sw, sh), tex(sw, sh)];
    for (const s of S) { gl.bindFramebuffer(gl.FRAMEBUFFER, s.fb); gl.clearColor(0.38, 0.38, 0.38, 1); gl.clear(gl.COLOR_BUFFER_BIT); }
  }

  // ---------- state ----------
  const ctl = {}; // live control values, filled by the UI
  const eye = { gains: [1, 1, 1], gain: 1 }; // current adaptation of the viewer
  let model = O.model({ od: 2.5 });
  let source = null, mirror = false, last = performance.now();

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

    // pass 3
    gl.useProgram(P3.p); gl.bindFramebuffer(gl.FRAMEBUFFER, null); gl.viewport(0, 0, W, H);
    gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, F.t); gl.uniform1i(P3.u.filt, 0);
    gl.activeTexture(gl.TEXTURE1); gl.bindTexture(gl.TEXTURE_2D, to.t); gl.uniform1i(P3.u.state, 1);
    gl.activeTexture(gl.TEXTURE2); gl.bindTexture(gl.TEXTURE_2D, srcTex); gl.uniform1i(P3.u.src, 2);
    gl.uniform1f(P3.u.local, ctl.local); gl.uniform1f(P3.u.edge, ctl.edge); gl.uniform1f(P3.u.split, ctl.split);
    gl.uniform2f(P3.u.px, 1 / W, 1 / H);
    gl.uniform2fv(P3.u.srcScale, scale); gl.uniform2fv(P3.u.srcOff, off); gl.uniform1f(P3.u.mirror, mirror ? 1 : 0);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);

    if (window.onSimFrame) window.onSimFrame(eye, tg);
  }
  requestAnimationFrame(frame);

  window.Sim = { ctl, eye, setSource, updateModel, get model() { return model; }, canvas };
}
