package com.wifiscan.hud

import android.opengl.GLES20
import android.util.Log

object Shaders {

    const val BG_VS = """
attribute vec2 aPos;
attribute vec2 aUv;
varying vec2 vUv;
varying vec2 vScr;
void main() {
    vUv = aUv;
    vScr = aPos * 0.5 + 0.5;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

    /** Camera post-process: Sobel edges + per-mode grading + scanlines/noise/vignette. */
    const val BG_FS = """
#extension GL_OES_EGL_image_external : require
precision mediump float;
uniform samplerExternalOES uTex;
uniform vec2 uTexel;
uniform float uTime;
uniform float uMode;
uniform vec2 uRes;
varying vec2 vUv;
varying vec2 vScr;

float lum(vec2 uv) { return dot(texture2D(uTex, uv).rgb, vec3(0.299, 0.587, 0.114)); }
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }

void main() {
    vec3 col = texture2D(uTex, vUv).rgb;
    float l = dot(col, vec3(0.299, 0.587, 0.114));
    vec2 t = uTexel * 1.5;
    float tl = lum(vUv + vec2(-t.x,  t.y)); float tc = lum(vUv + vec2(0.0,  t.y)); float tr = lum(vUv + vec2(t.x,  t.y));
    float ml = lum(vUv + vec2(-t.x, 0.0));                                          float mr = lum(vUv + vec2(t.x, 0.0));
    float bl = lum(vUv + vec2(-t.x, -t.y)); float bc = lum(vUv + vec2(0.0, -t.y)); float br = lum(vUv + vec2(t.x, -t.y));
    float gx = -tl - 2.0 * ml - bl + tr + 2.0 * mr + br;
    float gy = -tl - 2.0 * tc - tr + bl + 2.0 * bc + br;
    float e = smoothstep(0.08, 0.5, length(vec2(gx, gy)));

    vec2 px = vScr * uRes;
    float scan = 0.88 + 0.12 * sin(px.y * 1.4 + uTime * 8.0);
    float n = hash(px + fract(uTime) * 100.0);
    vec3 o;

    if (uMode < 0.5) {               // DEDSEC: desaturated city, white wireframe edges
        vec3 g = mix(vec3(l), col, 0.25) * 0.55;
        o = g + vec3(0.75, 1.0, 1.0) * e * 0.9;
        float glitch = step(0.995, hash(vec2(floor(px.y / 6.0), floor(uTime * 12.0))));
        o += vec3(0.0, 0.6, 0.8) * glitch * 0.25;
    } else if (uMode < 1.5) {        // T-800: red monochrome
        float k = pow(l, 0.8);
        o = vec3(k * 1.15, k * 0.12, k * 0.08) + vec3(1.0, 0.55, 0.4) * e * 0.8;
        o *= scan;
    } else if (uMode < 2.5) {        // OCP: cold blue with a targeting grid
        o = vec3(l * 0.25, l * 0.55, l * 0.95) + vec3(0.6, 0.9, 1.0) * e * 0.7;
        vec2 gpos = mod(px, 48.0);
        float grid = step(gpos.x, 1.0) + step(gpos.y, 1.0);
        o += vec3(0.2, 0.4, 0.7) * grid * 0.18;
        o *= 0.94 + 0.06 * sin(px.y * 0.7);
    } else if (uMode < 3.5) {        // NOSTROMO: green phosphor CRT
        float k = l * 0.6 + e * 0.9;
        o = vec3(0.12, 1.0, 0.35) * k;
        o *= 0.7 + 0.3 * step(0.5, fract(px.y / 3.0));
        o *= 0.92 + 0.08 * sin(uTime * 37.0);
        o += vec3(0.05, 0.2, 0.08) * (n - 0.5) * 0.6;
    } else {                         // SPECTRUM: plain grey, the signal colours stand out
        o = vec3(l) * 0.45 + vec3(0.8) * e * 0.35;
    }

    o += (n - 0.5) * 0.04;
    vec2 d = vScr - 0.5;
    o *= 1.0 - dot(d, d) * 1.3;      // vignette
    gl_FragColor = vec4(o, 1.0);
}
"""

    const val POINT_VS = """
uniform mat4 uMVP;
uniform float uScale;
uniform float uTime;
uniform vec4 uSrc;     // xyz + enabled
attribute vec3 aPos;
attribute float aVal;
varying float vVal;
varying float vPulse;
void main() {
    vec4 p = uMVP * vec4(aPos, 1.0);
    gl_Position = p;
    float d = distance(aPos, uSrc.xyz);
    // Animated wavefront rolling outward from the estimated emitter.
    float wave = 0.5 + 0.5 * sin(d * 6.2832 - uTime * 4.0);
    vPulse = mix(0.5 + 0.5 * sin(uTime * 2.0 + aPos.y * 4.0), wave, uSrc.w);
    vVal = aVal;
    gl_PointSize = clamp(uScale * (0.55 + 0.9 * aVal) / max(p.w, 0.05), 2.0, 160.0);
}
"""

    const val POINT_FS = """
precision mediump float;
uniform vec3 uLow;
uniform vec3 uMid;
uniform vec3 uHigh;
uniform float uGain;
varying float vVal;
varying float vPulse;
void main() {
    vec2 c = gl_PointCoord * 2.0 - 1.0;
    float r2 = dot(c, c);
    if (r2 > 1.0) discard;
    float core = exp(-r2 * 3.5);
    float ring = smoothstep(0.75, 0.9, sqrt(r2)) * (1.0 - smoothstep(0.9, 1.0, sqrt(r2)));
    vec3 col = vVal < 0.5 ? mix(uLow, uMid, vVal * 2.0) : mix(uMid, uHigh, (vVal - 0.5) * 2.0);
    float a = (core * (0.35 + 0.65 * vVal) + ring * 0.35) * (0.55 + 0.45 * vPulse) * uGain;
    gl_FragColor = vec4(col * a, a);
}
"""

    const val LINE_VS = """
uniform mat4 uMVP;
attribute vec3 aPos;
void main() { gl_Position = uMVP * vec4(aPos, 1.0); }
"""

    const val LINE_FS = """
precision mediump float;
uniform vec4 uColor;
void main() { gl_FragColor = uColor; }
"""

    fun program(vs: String, fs: String): Int {
        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) Log.e("Shaders", "link: " + GLES20.glGetProgramInfoLog(p))
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) Log.e("Shaders", "compile: " + GLES20.glGetShaderInfoLog(s))
        return s
    }
}
