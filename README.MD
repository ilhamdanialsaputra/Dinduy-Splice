# Dinduy Splice

> **WARNING: HEAVY WORK IN PROGRESS. DO NOT USE YET.**
> This repository is still an unfinished mess. Core features are missing, the interface is actively changing, and the builds are full of bugs. If you stumbled upon this repo early, please do not install the raw GitHub Actions artifact APKs expecting a functional video editor.

## What is this?

**Dinduy Splice** is an offline-first, open-source video and motion-graphics editor for Android built completely from scratch without bloated third-party wrappers like FFmpeg. Every part of the pipeline.from the custom `OpenGL ES` shader compositor and native `MediaCodec` video engine to the `AudioTrack` sound processor and Material 3 Expressive Jetpack Compose interface. is written in pure Kotlin.

Instead of cramming a cluttered desktop timeline onto a 6-inch screen, this project focuses on a clean, one-thumb mobile workflow featuring a context-aware keyframe curve selector, custom bezier physics, an upcoming portable ZIP template format, and a built-in compressed SFX bank. Everything is being developed and tested directly on a single Android smartphone without a PC or laptop.

## Current Status

Strictly pre-alpha. Wait for an official tag in the **Releases** tab before trying it out.

## License

Licensed under the **GNU General Public License v3.0 (GPL-3.0)**.
