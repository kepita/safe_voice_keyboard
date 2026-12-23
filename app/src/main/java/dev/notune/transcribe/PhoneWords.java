package dev.notune.transcribe;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/** The {@link KnownWords} kept on the phone. */
final class PhoneWords implements KnownWords {
    private final Context context;
    private final Supplier<String> language;
    private List<String> mine = Collections.emptyList();
    private long mineStamp = -1;

    /** @param language the language on the key */
    PhoneWords(Context context, Supplier<String> language) {
        this.context = context;
        this.language = language;
    }

    /** Loads the word list and the learned words in the background, ready for the first letter. */
    void load() {
        if (listLanguage() == null) return;
        list();
        LearnedWords.preload(context);
    }

    @Override
    public String language() {
        return language.get();
    }

    /** English and French have a word list; others none. */
    @Override
    public String listLanguage() {
        String l = language();
        return "en".equals(l) || "fr".equals(l) ? l : null;
    }

    @Override
    public WordSuggest list() {
        String l = listLanguage();
        return l == null ? null : WordSuggest.get(context, l);
    }

    @Override
    public LearnedWords learned() {
        return LearnedWords.peek(context);
    }

    @Override
    public void learnedChanged() {
        LearnedWords learned = learned();
        if (learned != null) learned.saveSoon(context);
    }

    /** Read again only when the dictionary changes. */
    @Override
    public List<String> mine() {
        File f = new File(context.getFilesDir(), Dictionary.FILE);
        long stamp = f.exists() ? f.lastModified() ^ (f.length() << 20) : 0;
        if (stamp != mineStamp) {
            mineStamp = stamp;
            List<String> list = new ArrayList<>();
            if (stamp != 0) {
                for (Dictionary.Word w : Dictionary.load(context).words) {
                    if (w.word != null && !w.word.trim().isEmpty()) list.add(w.word.trim());
                }
            }
            mine = list;
        }
        return mine;
    }

    @Override
    public FixedWords.Lookup lookup() {
        return FixedWords.lookup(context);
    }

    @Override
    public KeyLayout letters() {
        return Languages.layout(context, language());
    }

    @Override
    public boolean learns() {
        return BigKeysPrefs.learnTyping(context);
    }

    @Override
    public boolean fixesOnSpace() {
        return BigKeysPrefs.fixOnSpace(context);
    }
}
