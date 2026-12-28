package dev.notune.transcribe;

/**
 * What a panel of the Big keys ({@link SpeakScreen}, {@link KeyBoard},
 * {@link EmojiPanel}…) asks of the view around it, {@link BigKeysView}: what
 * concerns the other panels. What a key does to the text goes to
 * {@link BigKeysView.Host} instead.
 */
interface PanelHost {
    /** A key was used: closes the clipboard list, and what the keyboard had open. */
    void keyUsed();

    /** Stops reading aloud (most keys do). */
    void stopRead();

    /** The clipboard list opens over the keys, unless it is recording or writing. */
    void openClipboard();

    /** The corner key: the next layout. */
    void nextLayout();

    /** What the corner key says: where it goes next. */
    String nextLabel();

    /** The corner key held: every layout to pick from, and another keyboard. */
    void openMenu();

    /** The letters' held key shows its options (accents…), or no longer: they may need the words' room. */
    void optionsShown(boolean on);

    /** Makes {@code key} a delete key: a tap for a letter, held word by word. */
    void bindDelete(KeyView key);

    /** After a key in an e-mail address field: the address's check and its endings. */
    void refreshEmail();
}
