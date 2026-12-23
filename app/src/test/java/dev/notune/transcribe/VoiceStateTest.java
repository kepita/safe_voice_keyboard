package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import dev.notune.transcribe.VoiceState.Phase;

import org.junit.Test;

import java.util.EnumSet;

/** What the keyboard is doing with your voice: every change of it, and which keys are on then. */
public class VoiceStateTest {

    private final EnumSet<TextJob.Kind> running = EnumSet.noneOf(TextJob.Kind.class);
    private final VoiceState voice = new VoiceState(running::contains);
    private final TextJob job = TextJob.read(TextJob.Kind.VOICE_EDIT, new FakeField("see you"), false);

    /** The phase, and the keys that are on. */
    private void is(Phase phase, String keys) {
        assertEquals(phase, voice.phase());
        assertEquals(keys, (voice.speakOn() ? "speak " : "") + (voice.editOn() ? "edit " : "")
                + (voice.fixOn() ? "fix " : "") + (voice.languageOn() ? "language" : ""));
    }

    private static final String ALL = "speak edit fix language";

    /** Speak, then stop: the engine transcribes. */
    private void dictate(String app) {
        voice.listen(null, app, 1_000);
        voice.engine(EngineStatus.LISTENING);
        voice.stop(3_000);
        voice.engine(EngineStatus.TRANSCRIBING);
    }

    // --- The usual ways ---------------------------------------------------------------

    @Test
    public void aDictation() {
        is(Phase.IDLE, ALL);
        voice.listen(null, "mail", 1_000);
        is(Phase.LISTENING, "speak language");
        voice.engine(EngineStatus.LISTENING);
        is(Phase.LISTENING, "speak language");
        voice.stop(3_000);
        voice.engine(EngineStatus.TRANSCRIBING);
        is(Phase.WRITING, "");
        voice.engine(EngineStatus.READY);
        VoiceState.Take take = voice.transcribed();
        assertFalse(take.isEdit());
        assertEquals("mail", take.app);
        is(Phase.IDLE, ALL);
    }

    @Test
    public void aVoiceEdit() {
        voice.listen(job, "mail", 1_000);
        // The Edit key stops it.
        is(Phase.LISTENING_FOR_EDIT, "speak edit language");
        voice.stop(3_000);
        voice.engine(EngineStatus.TRANSCRIBING);
        assertTrue(voice.awaitsEdit());
        is(Phase.WRITING, "");
        voice.engine(EngineStatus.READY);
        assertSame(job, voice.transcribed().edit);
        assertFalse(voice.awaitsEdit());
        running.add(TextJob.Kind.VOICE_EDIT);
        is(Phase.EDITING, "speak fix language");
        running.clear();
        is(Phase.IDLE, ALL);
    }

    @Test
    public void autoFix() {
        running.add(TextJob.Kind.AUTO_FIX);
        is(Phase.FIXING, "speak edit language");
        // Speaking meanwhile is fine: it shows that.
        voice.listen(null, null, 1_000);
        is(Phase.LISTENING, "speak language");
    }

    @Test
    public void aDictationBeingCleanedUp() {
        voice.cleaning(true);
        is(Phase.WRITING, "speak language");
        voice.cleaning(false);
        is(Phase.IDLE, ALL);
    }

    @Test
    public void cancelled() {
        voice.listen(job, null, 1_000);
        VoiceState.Take take = voice.cancel(2_000);
        assertSame(job, take.edit);
        voice.engine(EngineStatus.CANCELED);
        is(Phase.IDLE, ALL);
        assertFalse("no text is on its way", voice.awaitsEdit());
        assertNull("nothing left to cancel", voice.cancel(2_500));
    }

    @Test
    public void twoDictationsInARow() {
        for (String app : new String[]{"mail", "chat"}) {
            dictate(app);
            voice.engine(EngineStatus.READY);
            assertEquals(app, voice.transcribed().app);
            is(Phase.IDLE, ALL);
        }
    }

    // --- The engine meanwhile ---------------------------------------------------------

    @Test
    public void aModelLoadingInTheBackgroundBlocksNothing() {
        voice.engine(EngineStatus.LOADING);
        is(Phase.IDLE, ALL);
        voice.listen(null, null, 1_000);
        for (EngineStatus s : new EngineStatus[]{EngineStatus.LOADING, EngineStatus.WAITING, EngineStatus.READY}) {
            assertFalse(voice.engine(s));
            // Speak is how it is stopped.
            is(Phase.LISTENING, "speak language");
        }
    }

    @Test
    public void waitingForTheModelAfterwards() {
        voice.listen(null, null, 1_000);
        voice.stop(2_000);
        voice.engine(EngineStatus.WAITING);
        is(Phase.WRITING, "");
    }

    // --- When it goes wrong -----------------------------------------------------------

    @Test
    public void aDictationThatFailsIsCountedOnce() {
        dictate("mail");
        assertTrue(voice.engine(EngineStatus.ERROR));
        // The next attempt may well work.
        is(Phase.IDLE, ALL);
        assertFalse(voice.engine(EngineStatus.ERROR));
        dictate("mail");
        assertTrue("the next one counts again", voice.engine(EngineStatus.NO_MODEL));
    }

    @Test
    public void anErrorWithoutADictation() {
        assertFalse(voice.engine(EngineStatus.ERROR));
        voice.listen(job, null, 1_000);
        voice.stop(1_100);
        assertFalse("a voice edit is no dictation", voice.engine(EngineStatus.ERROR));
    }

    @Test
    public void aDictationAfterAFailedVoiceEditIsADictation() {
        // Stopped too soon: "no audio recorded".
        voice.listen(job, null, 1_000);
        voice.stop(1_100);
        voice.engine(EngineStatus.ERROR);
        voice.listen(null, null, 5_000);
        is(Phase.LISTENING, "speak language");
        voice.stop(7_000);
        assertFalse(voice.awaitsEdit());
        assertFalse("typed, not taken for an instruction", voice.transcribed().isEdit());
    }

    @Test
    public void aTextThatComesAfterAnErrorIsStillKnown() {
        // Another model failed to load meanwhile: the instruction arrives all the same.
        voice.listen(job, null, 1_000);
        voice.stop(3_000);
        voice.engine(EngineStatus.ERROR);
        assertSame(job, voice.transcribed().edit);
    }

    @Test
    public void aTextOfNoKnownRecordingIsADictation() {
        VoiceState.Take take = voice.transcribed();
        assertFalse("never lost", take.isEdit());
        assertNull(take.app);
    }

    // --- A microphone that gives nothing -----------------------------------------------

    @Test
    public void aMicrophoneInUseElsewhereGivesNoSound() {
        assertFalse("not recording", voice.isSilent(60_000));
        voice.listen(null, null, 10_000);
        // Many phones give nothing at first.
        for (long t = 10_050; t < 12_000; t += 50) {
            voice.level(0f, t);
            assertFalse(voice.isSilent(t));
        }
        assertTrue(voice.isSilent(12_000));
        is(Phase.LISTENING, "speak language");
        voice.stop(13_000);
        assertFalse("over", voice.isSilent(13_000));
        assertFalse(voice.transcribed().isEdit());
        assertTrue("why the text is empty", voice.wasSilent());
    }

    @Test
    public void aQuietRoomIsNoSilence() {
        voice.listen(null, null, 10_000);
        // The least a 16-bit microphone can give.
        for (long t = 10_050; t < 60_000; t += 50) voice.level(6f / 32_768, t);
        assertFalse(voice.isSilent(60_000));
        voice.stop(60_000);
        voice.transcribed();
        assertFalse(voice.wasSilent());
    }

    @Test
    public void aCallTakesTheMicrophoneAndGivesItBack() {
        voice.listen(null, null, 10_000);
        voice.level(0.3f, 14_000);
        voice.level(0f, 15_000);
        assertFalse(voice.isSilent(15_000));
        // No level at all is no sound either: the stream may have died.
        assertTrue(voice.isSilent(16_000));
        voice.level(0.3f, 20_000);
        assertFalse(voice.isSilent(20_000));
        voice.stop(20_500);
        voice.transcribed();
        assertFalse(voice.wasSilent());
    }

    @Test
    public void theNextRecordingStartsAfresh() {
        voice.listen(null, null, 10_000);
        voice.stop(15_000);
        voice.transcribed();
        assertTrue(voice.wasSilent());
        voice.listen(null, null, 30_000);
        assertFalse(voice.isSilent(31_000));
        voice.level(0.2f, 31_000);
        voice.stop(32_000);
        voice.transcribed();
        assertFalse(voice.wasSilent());
        voice.transcribed();
        assertFalse("a text of no known recording", voice.wasSilent());
    }

    // --- A new recording while the last one is transcribed (auto-record) --------------

    @Test
    public void theNewRecordingGoesOnWhenTheTextArrives() {
        dictate("mail");
        voice.listen(null, "chat", 4_000);
        is(Phase.LISTENING, "speak language");
        voice.engine(EngineStatus.READY);
        assertEquals("each text to its own app", "mail", voice.transcribed().app);
        assertTrue(voice.isRecording());
        voice.stop(6_000);
        assertEquals("chat", voice.transcribed().app);
    }

    @Test
    public void bothTextsArriveInOrder() {
        voice.listen(job, "mail", 1_000);
        voice.stop(3_000);
        voice.listen(null, "chat", 4_000);
        voice.stop(6_000);
        assertSame(job, voice.transcribed().edit);
        assertFalse(voice.transcribed().isEdit());
    }

    // --- The other keyboard -----------------------------------------------------------

    @Test
    public void theOtherKeyboardComesOnceAfterTheDictation() {
        voice.listen(null, null, 1_000);
        voice.leaveAfterwards();
        voice.stop(2_000);
        assertTrue(voice.isLeaving());
        assertTrue(voice.takeLeave());
        assertFalse(voice.takeLeave());
    }

    @Test
    public void itIsForgottenWithTheNextRecording() {
        // Asked for during a voice edit, which has nothing to wait for.
        voice.listen(job, null, 1_000);
        voice.leaveAfterwards();
        voice.stop(2_000);
        voice.transcribed();
        voice.listen(null, null, 5_000);
        assertFalse("not after a later dictation", voice.isLeaving());
    }

    // --- Its times --------------------------------------------------------------------

    @Test
    public void howLongItTook() {
        assertTrue(Double.isNaN(voice.recordedSecs(500)));
        assertTrue(Double.isNaN(voice.waitedSecs(500)));
        voice.listen(null, null, 1_000);
        assertEquals("so far", 1.5, voice.recordedSecs(2_500), 1e-9);
        voice.stop(4_000);
        assertEquals(3.0, voice.recordedSecs(9_000), 1e-9);
        assertEquals(5.0, voice.waitedSecs(9_000), 1e-9);
        // While the next one is recorded, the last one's length isn't known any more.
        voice.listen(null, null, 6_000);
        assertTrue(Double.isNaN(voice.recordedSecs(9_000)));
        voice.cancel(6_500);
        assertEquals(0.5, voice.recordedSecs(9_000), 1e-9);
    }
}
