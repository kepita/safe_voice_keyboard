package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The Test box's load time: what the request waited for, not only what it loaded itself. */
public class LlmResultTest {

    @Test
    public void aWarmUpAheadCountsAsLoading() {
        // The warm-up loaded the model while the request waited: the engine says 0 s of loading.
        LlmEngine.Result r = new LlmEngine.Result("Fixed.", new double[]{0, 120, 0.4, 8, 1.2});
        r.waitSecs = 6.5;
        assertEquals(0, r.loadSecs, 0);
        assertEquals(6.5, r.readySecs(), 1e-9);
    }

    @Test
    public void aRequestThatLoadedItself() {
        LlmEngine.Result r = new LlmEngine.Result("Fixed.", new double[]{4.2, 120, 0.4, 8, 1.2});
        assertEquals(4.2, r.readySecs(), 1e-9);
    }

    @Test
    public void twoRunsForOneEdit() {
        // Commands that didn't fit, then the whole text: its time is both together.
        double[] commands = {1.5, 500, 0.3, 6, 0.4, 3, 1, 480};
        double[] whole = {0, 260, 0.2, 60, 3.0, 50, 45, 240};
        LlmEngine.Result r = new LlmEngine.Result("Fixed.", LlmEngine.both(commands, whole));
        assertEquals(1.5, r.loadSecs, 1e-9);
        assertEquals(3.9, LlmEngine.modelSecs(r), 1e-9);
        assertEquals(66, r.answerTokens);
        assertEquals(40, r.readTokens());
        // One run only, or no numbers.
        assertEquals(60, new LlmEngine.Result("", LlmEngine.both(null, whole)).answerTokens);
        assertEquals(0, new LlmEngine.Result("", LlmEngine.both(commands, null)).answerTokens);
    }
}
