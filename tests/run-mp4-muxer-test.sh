#!/usr/bin/env bash
# End-to-end Mp4Muxer test on the JVM: generates a small AV1 MP4 + AAC
# M4A with ffmpeg, runs the real Mp4Muxer against the android.media
# stubs in tests/stubs, then validates the output box structure and
# fully decodes it. Cases: plain, B-frame-reorder PTS, and a source
# whose moov sits beyond 16 MB (like a large 8K download).
set -euo pipefail
cd "$(dirname "$0")/.."

JAVA_HOME="${JAVA_HOME:-$HOME/workspace/.cache/jdk}"
if [ ! -x "$JAVA_HOME/bin/javac" ] && [ -x "$HOME/workspace/7zip-apk/env/jdk17/bin/javac" ]; then
  JAVA_HOME="$HOME/workspace/7zip-apk/env/jdk17"
fi
JAVAC="$JAVA_HOME/bin/javac"
JAVA="$JAVA_HOME/bin/java"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/media" "$WORK/classes"

ffmpeg -v error -y -f lavfi -i testsrc2=size=320x240:rate=30:duration=3 \
  -c:v libsvtav1 -preset 10 -g 60 -pix_fmt yuv420p10le "$WORK/media/video.mp4" 2>/dev/null
ffmpeg -v error -y -f lavfi -i sine=frequency=440:sample_rate=48000:duration=3 \
  -c:a aac -b:a 128k "$WORK/media/audio.m4a"
# H.264 is what the download ladder prefers; it must keep its avc1
# entry (regression: it was written as av01, giving audio-only files).
ffmpeg -v error -y -f lavfi -i testsrc2=size=640x360:rate=30:duration=3 \
  -c:v libx264 -preset veryfast -g 60 -bf 3 -pix_fmt yuv420p \
  "$WORK/media/video-h264.mp4"
ffmpeg -v error -y -f lavfi -i testsrc2=size=640x360:rate=30:duration=3 \
  -c:v libvpx-vp9 -b:v 800k -g 60 -pix_fmt yuv420p \
  "$WORK/media/video-vp9.mp4"
ffmpeg -v error -y -i "$WORK/media/video.mp4" -i "$WORK/media/audio.m4a" \
  -c copy "$WORK/media/reference.mp4"
python3 - "$WORK/media/video.mp4" "$WORK/media/video-padded.mp4" <<'PY'
import struct, sys
data = open(sys.argv[1], 'rb').read()
i = 0
while i + 8 <= len(data):
    size, typ = struct.unpack('>I4s', data[i:i + 8])
    if typ == b'moov':
        free_size = 17 * 1024 * 1024
        free = struct.pack('>I4s', free_size, b'free') + b'\0' * (free_size - 8)
        open(sys.argv[2], 'wb').write(data[:i] + free + data[i:])
        break
    i += size
PY

"$JAVAC" -d "$WORK/classes" \
  tests/stubs/android/media/MediaFormat.java \
  tests/stubs/android/media/MediaExtractor.java \
  tests/stubs/android/media/MediaMuxer.java \
  tests/stubs/android/media/MediaCodec.java \
  app/src/main/java/io/github/shivytyahoo/youglidetube/lite/core/Mp4Muxer.java \
  tests/TestMp4Muxer.java

run_case() {
  name="$1"; video="$2"; shift 2
  echo "===== $name ====="
  "$JAVA" "$@" -cp "$WORK/classes" TestMp4Muxer \
    "$video" "$WORK/media/audio.m4a" "$WORK/out-$name.mp4"
  python3 tests/validate_mp4.py "$WORK/out-$name.mp4"
  ffprobe -v error -show_entries stream=codec_name,width,height \
    -show_entries format=duration -of default=noprint_wrappers=1 \
    "$WORK/out-$name.mp4"
  ffmpeg -v error -i "$WORK/out-$name.mp4" -f null -
  echo "DECODE_OK $name"
}

run_case h264 "$WORK/media/video-h264.mp4"
run_case vp9 "$WORK/media/video-vp9.mp4"
run_case plain "$WORK/media/video.mp4"
run_case reorder "$WORK/media/video.mp4" -Dlite.test.reorderVideoPts=true
run_case padded "$WORK/media/video-padded.mp4"
echo "ALL MP4 MUXER TESTS PASSED"
