#!/usr/bin/env bash
# Makes the bench's clips from sentences.tsv with Piper voices:
#   pip install piper-tts      (and ffmpeg)
#   ./make-clips.sh OUT_DIR
# Each line of sentences.tsv: language, Piper voice, sentence (tab-separated).
# Voices are downloaded from https://huggingface.co/rhasspy/piper-voices once
# into OUT_DIR/voices. Writes OUT_DIR/list.tsv for the bench.
set -euo pipefail
out=${1:?output folder}
here=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$out/voices"
voices_json="$out/voices/voices.json"
[ -s "$voices_json" ] || curl -sL -o "$voices_json" https://huggingface.co/rhasspy/piper-voices/resolve/main/voices.json
: > "$out/list.tsv"
n=0
while IFS=$'\t' read -r lang voice text; do
  [ -z "$lang" ] || [ "${lang:0:1}" = "#" ] && continue
  if [ ! -s "$out/voices/$voice.onnx" ]; then
    for f in $(python3 -c "import json,sys;print(' '.join(p for p in json.load(open('$voices_json'))['$voice']['files'] if p.endswith(('.onnx','.onnx.json'))))"); do
      curl -sL -o "$out/voices/$(basename "$f")" "https://huggingface.co/rhasspy/piper-voices/resolve/main/$f"
    done
  fi
  n=$((n + 1))
  name=$(printf "%s_%03d.wav" "$lang" "$n")
  echo "$text" | python3 -m piper -m "$out/voices/$voice.onnx" -f "$out/raw.wav" >/dev/null 2>&1
  ffmpeg -nostdin -loglevel error -y -i "$out/raw.wav" -ar 16000 -ac 1 -c:a pcm_s16le "$out/$name"
  printf "%s\t%s\t%s\n" "$name" "$lang" "$text" >> "$out/list.tsv"
done < "$here/sentences.tsv"
rm -f "$out/raw.wav"
echo "$n clips in $out/list.tsv"
