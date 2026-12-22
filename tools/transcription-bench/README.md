# Transcription bench

The heavy test of the speech models, on a computer: every model given goes
over a set of clips with known text, the way the keyboard runs it, and the
results come out per model, with each pair's head-to-head.

- **As in the app:** the language of the clip is the language hint; a model
  that ignores the hint and writes several languages (Parakeet Ultra, TDT v3)
  gets the phrase before short dictations (4 s or less), taken out again
  (`src/lead.rs`, `src/model_kind.rs`, the app's own phrases in
  `app/src/main/assets/lead_phrase`). A model that doesn't write a clip's
  language isn't tried on it.
- **Per model:** clips, exact text (words compared without case or
  punctuation), word error rate, median and average time.
- **Head to head:** on the clips both wrote, the one with fewer word errors
  wins a clip.

```bash
pip install piper-tts
```

```bash
./make-clips.sh ~/bench
```

```bash
cargo run --release -- --clips ~/bench/list.tsv --models parakeet-ultra-Q4_K_M.gguf,whisper-small-Q8_0.gguf
```

`make-clips.sh` speaks `sentences.tsv` (short messages, where models mix up
languages, then longer ones, in French, English, Dutch, German, Spanish and
Italian) with Piper voices other than the phrases' own, into 16 kHz WAV files
and a `list.tsv`. Your own recordings work too: one line per clip,
`file.wav<TAB>language<TAB>what was said`. `BENCH_VERBOSE=1` prints each
text. `--no-hint` runs without the language hint, to see what
the hint changes (Nemotron 3.5 Best: 29 of the 36 English and French clips
exact with it, 26 without). `--pad-ms` (500 by default) puts silence around each clip, as a
recording has before you tap stop: streaming models such as Nemotron miss a
last word that ends the audio (with no silence, Nemotron wrote 56% of the
clips exactly; with 0.5 s, 68%). Transcription A/B in the app (developer mode) compares the same models
on your own dictations; this compares them on the same clips every time.
