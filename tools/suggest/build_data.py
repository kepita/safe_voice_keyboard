#!/usr/bin/env python3
"""Builds the word-suggestion data in app/src/main/assets/suggest/.

For each language (en, fr):
  {lang}_words.txt    word<TAB>zipf*10   about 50,000 words, most frequent first
  {lang}_pairs.txt    w1 w2<TAB>count    the most frequent word pairs
  {lang}_triples.txt  w1 w2 w3<TAB>count the 80,000 most frequent word triples

Words and frequencies come from wordfreq 3.1.1 (CC BY-SA 4.0). Pairs and
triples are counted from Tatoeba's sentences (CC BY 2.0 FR); "^" stands for
the start of a sentence. A word mostly written with a capital in the middle
of Tatoeba's sentences (a name, "I") keeps it.

Usage (needs `pip install wordfreq==3.1.1`):
  curl -O https://downloads.tatoeba.org/exports/per_language/fra/fra_sentences.tsv.bz2
  curl -O https://downloads.tatoeba.org/exports/per_language/eng/eng_sentences.tsv.bz2
  python3 tools/suggest/build_data.py DIR_WITH_THE_TWO_FILES
"""
import bz2
import math
import collections
import os
import re
import sys

import wordfreq

LANGS = {"en": "eng", "fr": "fra"}
WORDS = 50000
NGRAMS = 40000
TRIPLES = 80000
MIN_COUNT = 2
OUT = os.path.join(os.path.dirname(__file__), "..", "..", "app", "src", "main", "assets", "suggest")

# A word: letters, with apostrophes or hyphens inside.
TOKEN = re.compile(r"[^\W\d_]+(?:['-][^\W\d_]+)*")
# Tatoeba's stock characters: frequent there, rare in anyone's messages.
SKIP = {"tom", "mary", "john", "marie", "ken", "layla", "rima", "skura", "ziri", "sami", "mennad",
        "baya", "yanni", "tatoeba", "manon", "tizi", "boston"}


def skipped(t):
    """A stock character of Tatoeba's sentences, or their possessive (tom's)."""
    return t in SKIP or t.split("'")[0] in SKIP
# Single letters that are words.
SINGLE = {"en": {"a", "i"}, "fr": {"a", "à", "y"}}
# French elisions are typed as two parts (l' + homme): the keyboard joins them.
FR_CLITICS = {"l", "d", "j", "c", "qu", "n", "s", "m", "t"}
EN_CONTRACTION = re.compile(r"(n't|'m|'s|'re|'ll|'ve|'d)$")
# Real words that look like a contraction without its apostrophe: kept.
EN_KEEP = {"its", "well", "were", "wed", "shed", "hell", "ill", "cant", "wont", "id", "lets", "shell",
           "hed", "wee", "whos", "weve"}
# Roman numerals (ii, xiv, mcm), but not the words that happen to be one.
ROMAN = re.compile(r"^m{0,4}(cm|cd|d?c{0,3})(xc|xl|l?x{0,3})(ix|iv|v?i{0,3})$")
ROMAN_WORDS = {"mix", "dix", "mil", "ci", "mi", "di", "li", "vi", "cd", "dc", "mm", "cc", "xl", "lc"}


def words_for(lang, display, elided):
    """wordfreq's top words, cleaned; for French, plus the elided forms seen in Tatoeba (j'ai, l'homme)."""
    top = [w for w in wordfreq.top_n_list(lang, WORDS * 2) if TOKEN.fullmatch(w)]
    # Apostrophe words that can leave junk without it: English contractions (not
    # possessives), French words like aujourd'hui and quelqu'un.
    if lang == "en":
        apos = [w for w in top if "'" in w and EN_CONTRACTION.search(w) and not w.endswith("'s")]
    else:
        apos = [w for w in top if "'" in w and not EN_CONTRACTION.search(w)]
    zf = lambda w: wordfreq.zipf_frequency(w, lang)
    joined = {}
    stubs = {}
    for w in apos:
        z = zf(w)
        joined[w.replace("'", "")] = max(z, joined.get(w.replace("'", ""), 0))
        stubs[w.split("'")[0]] = max(z, stubs.get(w.split("'")[0], 0))
    zipf = {}
    dropped = []
    for w in top:
        if len(w) == 1 and w not in SINGLE[lang]:
            continue
        if len(w) >= 2 and ROMAN.match(w) and w not in ROMAN_WORDS:
            continue
        if lang == "fr" and (w in FR_CLITICS or EN_CONTRACTION.search(w)):
            continue
        # "dont" for don't, "aujourdhui" for aujourd'hui, and stubs like "aujourd"
        if "'" not in w and w not in EN_KEEP and (
                zf(w) < joined.get(w, 0) or (lang == "fr" and zf(w) < stubs.get(w, 0))):
            dropped.append(w)
            continue
        zipf[w] = wordfreq.zipf_frequency(w, lang)
        if len(zipf) >= WORDS:
            break
    for w, z in elided.items():
        if w not in zipf:
            zipf[w] = z
    print(lang, "dropped:", " ".join(dropped[:60]))
    rows = sorted(zipf.items(), key=lambda e: -e[1])
    return [(display.get(w, w), int(round(z * 10))) for w, z in rows]


def sentences(path):
    with bz2.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 3:
                yield parts[2].replace("\u2019", "'")


def count(path):
    tokens = collections.Counter()
    pairs = collections.Counter()
    triples = collections.Counter()
    cased = collections.Counter()
    lower = collections.Counter()
    for s in sentences(path):
        # Each sentence-like stretch: split at . ! ? … and line ends.
        for part in re.split(r"[.!?…;:]+", s):
            toks = TOKEN.findall(part)
            if not toks:
                continue
            for i, t in enumerate(toks):
                if i > 0:
                    (cased if t[0].isupper() else lower)[t.lower()] += 1
            seq = ["^"] + [t.lower() for t in toks]
            tokens.update(seq[1:])
            for i in range(1, len(seq)):
                a, b = seq[i - 1], seq[i]
                if skipped(a) or skipped(b):
                    continue
                pairs[(a, b)] += 1
                if i >= 2 and not skipped(seq[i - 2]):
                    triples[(seq[i - 2], a, b)] += 1
    display = {}
    for w, c in cased.items():
        if c >= 3 and c >= 4 * lower[w]:
            display[w] = w[0].upper() + w[1:]
    return pairs, triples, display, tokens


def write(name, rows):
    with open(os.path.join(OUT, name), "w", encoding="utf-8", newline="\n") as f:
        for key, value in rows:
            f.write(f"{key}\t{value}\n")


def main():
    src = sys.argv[1] if len(sys.argv) > 1 else "."
    os.makedirs(OUT, exist_ok=True)
    for lang, code in LANGS.items():
        pairs, triples, display, tokens = count(os.path.join(src, f"{code}_sentences.tsv.bz2"))
        elided = {}
        if lang == "fr":
            # Elided forms with their own frequency, from Tatoeba (Zipf: per billion words).
            total = sum(tokens.values())
            for t, c in tokens.items():
                if c >= 10 and "'" in t and t.split("'")[0] in FR_CLITICS:
                    elided[t] = math.log10(c / total * 1e9)
        words = words_for(lang, display, elided)
        known = {w.lower() for w, _ in words} | {"^"}

        def ok(gram):
            return all(t in known or (lang == "fr" and "'" in t) for t in gram)

        top_pairs = [(" ".join(k), c) for k, c in pairs.most_common() if c >= MIN_COUNT and ok(k)][:NGRAMS]
        top_triples = [(" ".join(k), c) for k, c in triples.most_common() if c >= MIN_COUNT and ok(k)][:TRIPLES]
        write(f"{lang}_words.txt", words)
        write(f"{lang}_pairs.txt", top_pairs)
        write(f"{lang}_triples.txt", top_triples)
        print(lang, len(words), "words,", len(top_pairs), "pairs,", len(top_triples), "triples")


if __name__ == "__main__":
    main()
