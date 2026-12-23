#!/usr/bin/env bash
# Runs the Rust unit tests on this computer, in seconds: no Android, no
# speech engine, no llama.cpp. Every source file of the app with a #[test]
# in it is compiled on its own (rustc --test) and run, so a new file with
# tests is picked up by itself.
# That only works for files that use nothing but the standard library. If one
# doesn't compile here, move the logic to test to a file of its own, as
# src/lead.rs and llm/src/text.rs do.
# Run from anywhere: tools/rust-tests.sh
set -uo pipefail
cd "$(dirname "$0")/.."

out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT

# (Anywhere on a line, but not in a comment.)
files=$(grep -rlE --include='*.rs' '^[^/]*#\[test\]' src llm/src | sort)
if [ -z "$files" ]; then
    echo "::error::No Rust tests found: did the sources move?"
    exit 1
fi

failed=()
for file in $files; do
    echo "== $file"
    # Unused here: what the tests don't call (the app does).
    if ! rustc --edition 2021 --test -A dead_code --crate-name rust_test -o "$out/test" "$file"; then
        echo "::error file=$file::Its tests don't compile on their own (see tools/rust-tests.sh)"
        failed+=("$file")
    elif ! "$out/test" --quiet; then
        echo "::error file=$file::Rust test failed"
        failed+=("$file")
    fi
done

if [ ${#failed[@]} -gt 0 ]; then
    echo "Rust tests failed: ${failed[*]}"
    exit 1
fi
echo "All Rust tests passed ($(echo "$files" | wc -l) files)."
