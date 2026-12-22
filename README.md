# Dicyanin research compendium

An interactive research compendium on **dicyanin**, the early-1900s cyanine dye used to sensitise photographic plates to deep red and near-infrared light, and later in Walter Kilner's "aura" screens.

Open `index.html` in any browser. It is a single self-contained page with:

- **Timeline, 1800–2026**: 37 entries across chemistry, photography and astronomy, vision science, Kilner and the aura, and popular culture. Each entry has its own bibliography and an evidence label (Established, Disputed claim, False, Unverified).
- **Screen model**: a live model of the light that passes through a dicyanin screen, built from the dye's measured absorption maxima in methanol (603.5 and 655.5 nm). Band widths are estimated.
- **What the screens do**: the vision-science explanation of Kilner's reports (dark adaptation, chromatic aberration, afterimages).
- **Fundamentals**, a **claims vs evidence** table, and a **full bibliography**. Sources marked "checked" were read or confirmed for this edition; the rest are standard citations.

Edition: December 2026.

## Camera simulator (`camera/`)

`camera/index.html` shows your phone or laptop camera as seen through a dicyanin (Kilner) screen.

- **Optics:** each pixel is turned into a smooth spectrum that matches its colour, multiplied by the screen's transmission (Beer–Lambert, dicyanine bands at 655.5 and 603.5 nm with strengths 218:63), then projected back through the CIE 1931 colour-matching functions. It all reduces to one 3×3 matrix per frame, run in WebGL2.
- **Eyes:** gradual colour and brightness adaptation (von Kries), rod vision in dim light, afterimages from staring, and edge contrast. The "Kilner's 30 s method" button runs his look-through-then-remove routine.
- **Limits:** an RGB camera can't measure spectra, the band widths and dye concentration of real screens are unknown, and no aura is added. The page explains these in full.

**Believer mode** (toggle at the top of the controls, or open `camera/#believer`) is for fun: it draws what aura believers and online dicyanin claims say you'll see. That means Kilner's etheric double, inner and outer aura, rays, aura colours, an "astral" shimmer, shadow figures, orbs and a scanner readout. People are found on the device by Google's MediaPipe selfie segmenter, vendored in `camera/vendor/mediapipe/` (Apache-2.0, about 15 MB) so it works offline. Each effect is matched to its claim and source on the page, and clearly labelled as not real.

The camera needs a secure page: serve the repository over https (for example GitHub Pages) or open it from `http://localhost`. Opening the file directly or inside an embedded preview falls back to a test scene and photo/video upload. The colour model lives in `camera/optics.js` and runs in Node too (`node -e "console.log(require('./camera/optics.js').model({od:2.6}).Yw)"`).

## Android app

`android/` wraps the compendium and the camera simulator in a small WebView app (package `com.dicyanin.compendium`, Android 5.0+). Pages are served from a local https origin so the live camera works; the app asks for camera permission the first time you press "Use camera". Snapshots are saved to Pictures/Dicyanin. Source and bibliography links open in the phone's browser. Build on Ubuntu with:

```
sudo apt-get install aapt dalvik-exchange zipalign apksigner android-sdk-platform-23
android/build.sh            # writes android/build/dicyanin.apk
```

Set `KEYSTORE` and `KS_PASS` to sign with an existing key so updates install over the previous version.
