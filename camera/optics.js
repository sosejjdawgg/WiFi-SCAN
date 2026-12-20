// Spectral model of a dicyanin (Kilner) screen and the 3x3 colour transforms
// that approximate it on RGB camera frames.
//
// Pipeline per pixel (all linear, so it collapses to matrices):
//   camera sRGB -> linear RGB -> plausible smooth spectrum (metamer)
//   -> multiply by screen transmission T(lambda)
//   -> CIE 1931 cone-ish (XYZ) and scotopic rod (V') responses -> linear sRGB
(function (root) {
  'use strict';

  const WL0 = 380, WL1 = 780, STEP = 5;
  const WL = [];
  for (let l = WL0; l <= WL1; l += STEP) WL.push(l);

  // Asymmetric Gaussian (Wyman, Sloan & Shirley 2013, JCGT 2(2)).
  const g = (l, mu, s1, s2) => {
    const s = l < mu ? s1 : s2;
    const t = (l - mu) / s;
    return Math.exp(-0.5 * t * t);
  };

  // CIE 1931 2-degree colour matching functions, multi-lobe fit (Wyman et al. 2013).
  function cmf(l) {
    return [
      1.056 * g(l, 599.8, 37.9, 31.0) + 0.362 * g(l, 442.0, 16.0, 26.7) - 0.065 * g(l, 501.1, 20.4, 26.2),
      0.821 * g(l, 568.8, 46.9, 40.5) + 0.286 * g(l, 530.9, 16.3, 31.1),
      1.217 * g(l, 437.0, 11.8, 36.0) + 0.681 * g(l, 459.0, 26.0, 13.8),
    ];
  }

  // CIE 1951 scotopic luminosity V'(lambda), asymmetric Gaussian fit (peak 507 nm).
  const vScot = l => g(l, 507, 42, 52);

  // Dicyanin absorbance shape, peak-normalised. Measured maxima of dicyanine in
  // methanol are 655.5 nm (main band) and 603.5 nm (vibronic shoulder) with
  // strengths 218:63 (Merck Index). Band widths are not tabulated; 'breadth'
  // sets them. Narrow bands give a blue-green filter; broad bands, as in a
  // concentrated or aggregated solution, give the violet colour described for
  // the Hoechst dye (Beyer 1886), passing blue-violet plus some deep red.
  const SHOULDER = 63 / 218, SPLIT = 655.5 - 603.5;
  function absorbanceShape(l, peak, breadth) {
    const b = breadth;
    return g(l, peak, 18 + 52 * b, 30 + 10 * b) + SHOULDER * g(l, peak - SPLIT, 16 + 30 * b, 22)
      + 0.02 * g(l, 560, 80, 120);
  }

  function transmission(params) {
    const { peak = 655.5, od = 2.0, fade = 0, breadth = 1 } = params || {};
    const glass = 0.92; // two soda-lime plates, Fresnel losses only
    const amax = Math.max(...WL.map(l => absorbanceShape(l, peak, breadth)));
    const eff = od * (1 - fade);
    return WL.map(l => glass * Math.pow(10, -eff * absorbanceShape(l, peak, breadth) / amax));
  }

  // XYZ (D65) <-> linear sRGB
  const XYZ2RGB = [
    [3.2404542, -1.5371385, -0.4985314],
    [-0.9692660, 1.8760108, 0.0415560],
    [0.0556434, -0.2040259, 1.0572252],
  ];
  const RGB2XYZ = [
    [0.4124564, 0.3575761, 0.1804375],
    [0.2126729, 0.7151522, 0.0721750],
    [0.0193339, 0.1191920, 0.9503041],
  ];
  // Hunt-Pointer-Estevez cone space (D65-normalised) for von Kries adaptation.
  // Unlike the sharpened CAT02 space it stays positive for real, narrow-band
  // light such as what passes the screen.
  const HPE = [
    [0.4002, 0.7076, -0.0808],
    [-0.2263, 1.1653, 0.0457],
    [0, 0, 0.9182],
  ];

  const mul = (A, B) => A.map(r => B[0].map((_, j) => r.reduce((s, v, k) => s + v * B[k][j], 0)));
  const mv = (A, v) => A.map(r => r[0] * v[0] + r[1] * v[1] + r[2] * v[2]);
  function inv(m) {
    const [a, b, c] = m[0], [d, e, f] = m[1], [g2, h, i] = m[2];
    const A = e * i - f * h, B = -(d * i - f * g2), C = d * h - e * g2;
    const det = a * A + b * B + c * C;
    return [
      [A / det, -(b * i - c * h) / det, (b * f - c * e) / det],
      [B / det, (a * i - c * g2) / det, -(a * f - c * d) / det],
      [C / det, -(a * h - b * g2) / det, (a * e - b * d) / det],
    ];
  }
  const diag = v => [[v[0], 0, 0], [0, v[1], 0], [0, 0, v[2]]];

  // Three smooth basis spectra. A camera RGB triple is turned into the unique
  // combination of these that reproduces it exactly (a metamer), which is the
  // best an RGB sensor allows: real spectra with the same RGB can differ.
  const BASIS = WL.map(l => [g(l, 452, 28, 38), g(l, 543, 38, 40), g(l, 612, 36, 90)]);

  function integrate(T, weight) {
    // returns 3x3: rows = response channels of weight(), cols = basis
    const out = [[0, 0, 0], [0, 0, 0], [0, 0, 0]];
    WL.forEach((l, n) => {
      const w = weight(l);
      for (let r = 0; r < 3; r++) for (let c = 0; c < 3; c++) out[r][c] += w[r] * T[n] * BASIS[n][c] * STEP;
    });
    return out;
  }

  const ONES = WL.map(() => 1);
  const P = integrate(ONES, cmf);           // XYZ of each basis spectrum
  const K = inv(mul(XYZ2RGB, P));           // linear RGB -> basis weights
  const rodOf = T => {
    const v = [0, 0, 0];
    WL.forEach((l, n) => { for (let c = 0; c < 3; c++) v[c] += vScot(l) * T[n] * BASIS[n][c] * STEP; });
    return [0, 1, 2].map(j => v[0] * K[0][j] + v[1] * K[1][j] + v[2] * K[2][j]);
  };
  const rodWhite = rodOf(ONES).reduce((a, b) => a + b, 0);

  // Everything the renderer needs for one set of screen parameters.
  function model(params) {
    const T = transmission(params);
    const F = mul(mul(XYZ2RGB, integrate(T, cmf)), K);    // linear RGB -> filtered linear RGB
    const rod = rodOf(T).map(v => v / rodWhite);           // linear RGB -> rod signal (white, no filter = 1)
    const white = mv(F, [1, 1, 1]);
    const Yw = mv(RGB2XYZ, white)[1];
    const rodT = rod.reduce((a, b) => a + b, 0);
    return { T, F, rod, white, Yw, rodT, purkinje: rodT / Yw, spectrumOf: rgb => specOf(rgb) };
  }

  function specOf(rgb) {
    const c = mv(K, rgb);
    return BASIS.map(b => b[0] * c[0] + b[1] * c[1] + b[2] * c[2]);
  }

  // Von Kries gains (in HPE space) that would make 'white' look neutral,
  // scaled so luminance is unchanged. degree 0..1.
  function adaptGains(white, degree) {
    const lms = mv(HPE, mv(RGB2XYZ, white));
    const ref = mv(HPE, mv(RGB2XYZ, [1, 1, 1]));
    let gn = lms.map((v, i) => Math.pow(Math.min(30, ref[i] / Math.max(v, ref[i] / 30)), degree));
    const M = adaptMatrix(gn);
    const y0 = mv(RGB2XYZ, white)[1], y1 = mv(RGB2XYZ, mv(M, white))[1];
    const s = y0 / Math.max(y1, 1e-9);
    return gn.map(v => v * s);
  }
  // linear RGB -> linear RGB matrix for LMS gains
  const CAT_RGB = mul(HPE, RGB2XYZ), CAT_RGB_INV = inv(CAT_RGB);
  const adaptMatrix = gains => mul(CAT_RGB_INV, mul(diag(gains), CAT_RGB));

  // Approximate colour of a wavelength for drawing the chart.
  function wlColor(l) {
    l = Math.min(Math.max(l, 400), 660); // the analytic fit is poor in the far tails
    const rgb = mv(XYZ2RGB, cmf(l)).map(v => Math.max(0, v));
    const m = Math.max(...rgb, 1e-6);
    return rgb.map(v => Math.round(255 * Math.pow(v / m, 1 / 2.2)));
  }

  const api = { WL, cmf, vScot, transmission, model, adaptGains, adaptMatrix, mul, mv, inv, RGB2XYZ, wlColor, specOf };
  if (typeof module !== 'undefined' && module.exports) module.exports = api; else root.Optics = api;
})(typeof self !== 'undefined' ? self : this);
