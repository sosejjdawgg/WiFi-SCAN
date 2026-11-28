# SIGINT//3D: see WiFi in 3D space

An Android app that turns your phone into a WiFi scanner. Walk around and the
radio field around you becomes a glowing 3D voxel cloud. It is drawn on top of
your camera feed, styled after the HUDs in Watch Dogs, The Terminator, RoboCop
and Alien.

**Install:** download [`release/SIGINT3D.apk`](release/SIGINT3D.apk) to your phone, open it and allow
"install unknown apps". Android 8.0+ is required. ARCore is recommended but optional.

## Inspiration

This app is based on [Neumi/3D_wifi_scanner](https://github.com/Neumi/3D_wifi_scanner).
That project moves an ESP32 around a grid on a 3D-printer gantry, records RSSI
at each point and plots the volume. It is good enough to show standing-wave
nodes about 12.5 cm apart, which is the 2.4 GHz wavelength. This app uses the
same idea (sample RSSI at known 3D positions, voxelise, colour-map) but swaps
the gantry for the phone. **ARCore 6DoF tracking provides the position, and
your own movement is the scan path.** No code was copied, because that repository has no license.

## How it works

| Piece | What it does |
|---|---|
| `WifiSampler` | Polls the connected AP's RSSI 5x/s and runs full scans of all nearby APs. Each reading is stamped with the phone's current 3D position. |
| `SignalField` | Sparse 18 cm voxel grid per BSSID that averages, peak-holds and counts samples. Estimates the emitter as a power-weighted centroid of the strongest voxels. |
| `ScanRenderer` | OpenGL ES 2.0. Draws the camera feed through a per-mode post-process (Sobel edges, colour grading, scanlines, noise), the voxel cloud as additive glowing sprites with a wavefront animated outward from the estimated source, ripple rings and a beacon on the source, and your walked trail. |
| `HudView` | Boot sequence, reticles, a lock-on box that follows the projected source (an edge arrow when it's off-screen), an Alien-style motion tracker with range readout and audio pings that speed up as the signal gets stronger, Watch Dogs-style network profiles (SSID, BSSID, channel, band, security), an RSSI sparkline and telemetry. |
| `SensorPose` | Fallback when ARCore isn't available: rotation-vector orientation plus step-detector dead reckoning. |

## Controls

- **MODE**: cycle vision modes: `PROFILER` (Watch Dogs), `CYBERDYNE` (T-800 red), `OCP DIRECTIVE` (RoboCop blue),
  `MOTION TRACKER` (Alien green phosphor), `SPECTRUM` (rainbow heatmap, as in the original plots).
- **VIEW**: switch between the first-person AR overlay and **ORBIT**, a holographic third-person view of the whole
  scanned volume. In ORBIT, drag to rotate and pinch to zoom; your phone shows as a frustum.
- **TARGET**: cycle which access point is visualised. Every AP in range is mapped at once, and this picks which one you see.
- **SCAN / HOLD**: pause or resume recording. **PING**: request a scan now. **SOUND**: tracker beeps on or off.
- **RESET**: clear the map. **EXPORT**: share a CSV (`x_m,y_m,z_m,rssi_avg_dbm,rssi_peak_dbm,samples,bssid,ssid`).

## Tips for a good scan

- Grant **location** (Android requires it to read WiFi scans) and turn location services on. Also grant **camera** for AR.
- Move slowly and sweep the phone up and down as well as side to side to fill the volume. Circle the router to
  pull the source estimate onto it.
- Being **connected** to the network you're mapping gives the densest data. Other APs are mapped from scans, which
  Android throttles to about 4 every 2 minutes. To lift that, turn off *Developer options → Wi-Fi scan throttling*.
- Android only refreshes the connected RSSI every few seconds, so slower movement gives a sharper map.

## Build

```
./gradlew assembleRelease   # -> app/build/outputs/apk/release/app-release.apk
```
The release build is signed with the debug key so it installs directly. CI (`.github/workflows/build.yml`)
builds the APK on every push and uploads it as an artifact.
