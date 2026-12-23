//! The language model's work on plain token lists and text: guessing the next
//! tokens, finding a prompt's shared start, cleaning the raw answer. Apart
//! from the model, so it can be tested on a computer.

use llama_cpp_2::token::LlamaToken;

/// How many tokens two token lists share at their start.
pub fn common_start(a: &[LlamaToken], b: &[LlamaToken]) -> usize {
    a.iter().zip(b).take_while(|(x, y)| x == y).count()
}

/// Prompt lookup: guesses the next tokens by finding the most recent earlier
/// occurrence of the last 3 (else 2, else 1) tokens in `history` (prompt +
/// answer so far) and proposing what followed it. A clean-up mostly copies
/// the dictation, so the guesses are often right; wrong ones only cost a bit
/// of extra work, as every guess is checked against the model's own choice.
pub fn draft(history: &[LlamaToken], max: usize, min_n: usize) -> Vec<LlamaToken> {
    for n in (min_n.max(1)..=3).rev() {
        if history.len() <= n {
            continue;
        }
        let tail_start = history.len() - n;
        let tail = &history[tail_start..];
        // A single matching token is a weaker hint: guess less after it.
        let limit = if n == 1 { max.min(3) } else { max };
        for i in (0..tail_start).rev() {
            if &history[i..i + n] == tail {
                let start = i + n;
                let stop = (start + limit).min(history.len());
                if start < stop {
                    return history[start..stop].to_vec();
                }
            }
        }
    }
    Vec::new()
}

/// Drops thinking blocks and stray turn markers from the raw answer.
pub fn clean_output(raw: &str) -> String {
    let mut text = raw.to_string();
    for (open, close) in [("<think>", "</think>"), ("<|channel>", "<channel|>")] {
        while let Some(start) = text.find(open) {
            match text[start..].find(close) {
                Some(rel) => text.replace_range(start..start + rel + close.len(), ""),
                None => text.truncate(start),
            }
        }
    }
    for marker in ["<turn|>", "<|im_end|>", "<end_of_turn>", "<eos>", "</s>", "<pad>"] {
        text = text.replace(marker, "");
    }
    text.trim().to_string()
}

#[cfg(test)]
mod tests {
    use super::{clean_output, common_start, draft};
    use llama_cpp_2::token::LlamaToken;

    fn t(ids: &[i32]) -> Vec<LlamaToken> {
        ids.iter().map(|&i| LlamaToken::new(i)).collect()
    }

    #[test]
    fn draft_follows_the_latest_match() {
        // "1 2 3 4 5 | 9 2 3" -> after "2 3" came "4 5 9 2 3" (capped at 4)
        assert_eq!(draft(&t(&[1, 2, 3, 4, 5, 9, 2, 3]), 4, 2), t(&[4, 5, 9, 2]));
        // the most recent earlier occurrence wins (a single token: at most 3)
        assert_eq!(draft(&t(&[7, 1, 7, 2, 8, 9, 7]), 8, 1), t(&[2, 8, 9]));
        // with a 2-token minimum, a single matching token isn't enough
        assert!(draft(&t(&[7, 1, 7, 2, 8, 7]), 8, 2).is_empty());
    }

    #[test]
    fn draft_prefers_longer_ngrams_and_handles_no_match() {
        // "5 6" matches at the start; "6" alone also matches later on
        assert_eq!(draft(&t(&[5, 6, 1, 6, 2, 5, 6]), 2, 1), t(&[1, 6]));
        assert!(draft(&t(&[1, 2, 3]), 8, 1).is_empty());
        assert!(draft(&t(&[1, 2, 1, 2]), 0, 1).is_empty());
    }

    #[test]
    fn common_start_counts_the_shared_tokens() {
        assert_eq!(common_start(&t(&[1, 2, 3, 4]), &t(&[1, 2, 9])), 2);
        assert_eq!(common_start(&t(&[1, 2]), &t(&[1, 2, 3])), 2);
        assert_eq!(common_start(&t(&[5]), &t(&[1])), 0);
        assert_eq!(common_start(&t(&[]), &t(&[1])), 0);
    }

    #[test]
    fn strips_thinking_and_markers() {
        assert_eq!(clean_output("<think>\nhmm\n</think>\n\nHello."), "Hello.");
        assert_eq!(clean_output("<|channel>thought x<channel|>Hi<turn|>"), "Hi");
        assert_eq!(clean_output("Text<|im_end|>"), "Text");
        assert_eq!(clean_output("<think>never closed"), "");
        assert_eq!(clean_output("Done.<pad><pad>"), "Done.");
    }
}
