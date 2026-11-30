# SmoothCam 5.0 — Liquid Glass Edition

Native Android project scaffold for `com.smoothcam.app`.

## Project contract

- Version: `5.0` / versionCode `50`
- minSdk 26, targetSdk 36, compileSdk 36
- Kotlin + Camera2 + OpenGL ES 3.0 + MediaCodec/MediaMuxer foundations
- Indonesian default locale; English resources included
- Release ABI split configured for `arm64-v8a`
- R8 full mode and resource shrinking enabled for release

## Build requirements

- JDK 17
- Android SDK Platform 36
- Android Build Tools compatible with AGP 8.10.1
- Gradle 8.11.1 (wrapper files are not included in this initial source scaffold)

Open the project in Android Studio and allow Gradle sync. Alternatively, with Gradle 8.11.1 installed:

```bash
gradle --version
gradle :app:assembleDebug
gradle :app:assembleRelease
```

The release build is ABI-split and produces an arm64-v8a APK. A release APK may be unsigned unless signing is configured.

## Current implementation boundary

This is an initial compilable-structure scaffold, not a finished camera application. It includes:
- Activity entry point and runtime camera permission request
- Camera2 capability enumeration foundation
- GLES 3.0 preview surface foundation
- hardware audit data model and collector
- mode/stabilization contracts
- shader placeholders and resource/localization structure

Not implemented yet: active Camera2 capture session, OES external texture producer, shared EGL recording tee, gyro timestamp fusion, segmentation inference, LUT pipeline, audio muxing, full Liquid Glass effects, and the eight complete shooting workflows. Do not treat the feature declarations as hardware-validated.

## Suggested implementation sequence

1. Run the first build and install on the target device.
2. Implement Camera2 lifecycle and preview SurfaceTexture.
3. Implement shared EGL context, OES texture, FBO passes, and display/encoder surfaces.
4. Add timestamp-aligned sensor fusion and EIS.
5. Add capture/recording, then bokeh and LUT.
6. Add hardware-tier policy only after audit data is collected.
7. Add instrumentation tests and device capability reports.

## Device validation

Export audit output from the app's Diagnostics screen once the audit UI is implemented. Never infer 4K60, high-speed, physical lens, or encoder support from marketing specifications alone.
