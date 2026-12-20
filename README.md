# Dicyanin research compendium

An interactive research compendium on **dicyanin**, the early-1900s cyanine dye used to sensitise photographic plates to deep red and near-infrared light, and later in Walter Kilner's "aura" screens.

Open `index.html` in any browser. It is a single self-contained page with:

- **Timeline, 1800–2026**: 37 entries across chemistry, photography and astronomy, vision science, Kilner and the aura, and popular culture. Each entry has its own bibliography and an evidence label (Established, Disputed claim, False, Unverified).
- **Screen model**: a live model of the light that passes through a dicyanin screen, built from the dye's measured absorption maxima in methanol (603.5 and 655.5 nm). Band widths are estimated.
- **What the screens do**: the vision-science explanation of Kilner's reports (dark adaptation, chromatic aberration, afterimages).
- **Fundamentals**, a **claims vs evidence** table, and a **full bibliography**. Sources marked "checked" were read or confirmed for this edition; the rest are standard citations.

Edition: December 2026. A camera-based dicyanin-glasses simulator will be added to this repository separately.

## Android app

`android/` wraps `index.html` in a small WebView app (package `com.dicyanin.compendium`, Android 5.0+). Source and bibliography links open in the phone's browser. Build on Ubuntu with:

```
sudo apt-get install aapt dalvik-exchange zipalign apksigner android-sdk-platform-23
android/build.sh            # writes android/build/dicyanin.apk
```

Set `KEYSTORE` and `KS_PASS` to sign with an existing key so updates install over the previous version.
