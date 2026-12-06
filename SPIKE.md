> CATATAN: dokumen ini usang. Preview kini GL + decoder HW + proxy, jam utama dari audio, export GPU. Lihat CHANGES.md.

# Spike render/export (keputusan)
Media3 Composition/Transformer tidak dipakai. Fallback sesuai prompt: kompositor sendiri di Engine.kt.
- renderFrame(project, t) = satu sumber kebenaran; Painter.draw(Canvas) dipakai preview (Compose) dan export (Surface MediaCodec via lockHardwareCanvas).
- Preview: frame video di-decode di thread terpisah (MediaMetadataRetriever, cache LRU); audio via ExoPlayer per klip.
- Export: H.264 -> MediaMuxer MP4 -> MediaStore (Movies/DinduySplice), WorkManager foreground (dataSync).
- Belum terverifikasi di perangkat (tidak ada toolchain di sesi ini).
