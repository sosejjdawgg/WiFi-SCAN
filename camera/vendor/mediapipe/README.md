# MediaPipe Tasks Vision (vendored)

- `vision_bundle.js`, `wasm/vision_wasm_internal.js`, `wasm/vision_wasm_internal.wasm` and `LICENSE`:
  from the npm package `@mediapipe/tasks-vision@1.3.0`, unchanged.
- `selfie_segmenter.tflite`: Google's MediaPipe selfie segmenter model (float16), from
  `storage.googleapis.com/mediapipe-models/image_segmenter/selfie_segmenter/float16/latest/`.

Copyright Google LLC, Apache License 2.0 (see `LICENSE`). The package's full third-party
NOTICE file is at https://www.npmjs.com/package/@mediapipe/tasks-vision.

Believer mode uses it, on the device, to find people in the frame so the "aura" can be drawn
around them. It is kept here so the page and the Android app work offline. If it fails to load,
believer mode falls back to a skin-tone mask.
