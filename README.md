# SIGINT//3D: see WiFi in 3D space

An Android app that turns your phone into a WiFi/BLE sensing scanner, built on the wifi-3d-fusion pipeline. Walk around and the
radio field around you becomes a glowing 3D voxel cloud. It is drawn on top of
your camera feed, styled after the HUDs in Watch Dogs, The Terminator, RoboCop
and Alien.

**Install:** download [`release/SIGINT3D.apk`](release/SIGINT3D.apk) to your phone, open it and allow
"install unknown apps". Android 8.0+ is required. ARCore is recommended but optional.

## Built on wifi-3d-fusion

The sensing core is a port of [MaliosDark/wifi-3d-fusion](https://github.com/MaliosDark/wifi-3d-fusion)
(Apache-2.0, see [`NOTICE`](NOTICE)), re-hosted from a Linux PC onto the phone:

| wifi-3d-fusion | Here |
|---|---|
| `realtime_detector.py`: windowed amplitude variance, threshold, debounce | `fusion/MovementDetector.kt`: one detector per link (every WiFi AP, every BLE device, every ESP32) |
| `preprocess/csi.py`: phase unwrap, linear detrend, z-score | `fusion/CsiPreprocess.kt` (unit-tested against numpy) |
| `csi_sources/esp32_udp.py`: CSI JSON on UDP 5566 | `fusion/Esp32UdpSource.kt`: the phone listens on 5566, and also accepts ESP32-CSI-Tool CSV lines |
| `csi_sources/monitor_radiotap.py`: RSSI as amplitude | Phone WiFi RSSI + **BLE RSSI** (several reports a second, no monitor mode needed) |
| `csi_sources/dummy_sim.py` | `fusion/SimCsiSource.kt` (**SIM** button, always labelled as simulated) |
| Open3D point cloud + Alien-theme ground particles | **SCOPE** view: 3D waterfall point cloud (subcarrier or link x time x amplitude) over rippling ground particles |
| 3D Wi-Fi Scanner bridge (RSSI volumes) | AR / ORBIT views: ARCore-tracked voxel map |

**What was not ported, and why:** wifi-3d-fusion's web dashboard (`run_js_visualizer.py`) does not compute
people from the signal. Its frame processor substitutes `np.random.normal` noise for the input, and the pipeline
always adds 1-3 "persons" at random positions around a fixed point, with random skeletons and random ReID
features. Person-in-WiFi-3D pose is an external model that's off by default and needs a checkpoint and a GPU.
This app shows only what it actually measures.

### Without extra hardware vs. with an ESP32

- **Phone only:** movement detection on WiFi and BLE RSSI links. A person moving through a link's path makes
  its RSSI fluctuate, and the detector flags that link. BLE devices that stay put (TV, speaker, smart hub) make
  the best links. Keep the phone still while sensing, because moving the phone also changes RSSI.
- **Optional ESP32 (~$5):** flash [ESP32-CSI-Tool](https://github.com/StevenMHernandez/ESP32-CSI-Tool) (or any
  firmware that sends wifi-3d-fusion's JSON), and point its UDP output at the phone IP shown in SCOPE, port 5566.
  You get real per-subcarrier CSI, which is far more sensitive than RSSI.
- Stock Android cannot read CSI from the phone's own WiFi chip, so CSI needs that external board.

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
- **VIEW** also cycles to **SCOPE**, the wifi-3d-fusion movement-detector console with per-link score bars.
- **TARGET**: cycle which access point or BLE device is mapped in 3D. Every one in range is recorded at once.
- **SCAN / HOLD**: pause or resume recording. **SENS**: detector sensitivity (LO/MED/HI). **SIM**: simulated CSI demo.
- **PING**: request a WiFi scan now. **SOUND**: tracker beeps and motion alerts on or off.
- **RESET**: clear everything. **EXPORT**: share two CSVs, the 3D map
  (`x_m,y_m,z_m,rssi_avg_dbm,rssi_peak_dbm,samples,id,name`) and motion events
  (`unix_ms,kind,link_id,label,score,threshold_ratio,phone_x,phone_y,phone_z`).
- During motion a red **MOVEMENT** banner flashes. Disturbed links glow red as beams to their mapped source and
  blink on the motion tracker.

## Tips for a good scan

- Grant **location** (Android requires it to read WiFi scans) and turn location services on. Grant **camera** for
  AR and **nearby devices** for BLE, and turn Bluetooth on.
- Move slowly and sweep the phone up and down as well as side to side to fill the volume. Circle the router to
  pull the source estimate onto it.
- Being **connected** to the network you're mapping gives the densest data. Other APs are mapped from scans, which
  Android throttles to about 4 every 2 minutes. To lift that, turn off *Developer options → Wi-Fi scan throttling*.
- Android only refreshes the connected RSSI every few seconds, so slower movement gives a sharper map.

## Build

```
./gradlew assembleRelease      # -> app/build/outputs/apk/release/app-release.apk
./gradlew testReleaseUnitTest  # port parity tests vs. wifi-3d-fusion numpy maths
```
The release build is signed with the debug key so it installs directly. CI (`.github/workflows/build.yml`)
builds the APK on every push and uploads it as an artifact.
