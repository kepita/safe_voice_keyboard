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
}
