package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Locale;

/** The dashboard's numbers, in the phone's own format. */
public class MetricsDashboardTest {

    private Locale before;

    @Before
    public void english() {
        before = Locale.getDefault();
        Locale.setDefault(Locale.UK);
    }

    @After
    public void asItWas() {
        Locale.setDefault(before);
    }

    @Test
    public void wholePercentages() {
        assertEquals("0%", MetricsDashboard.percent(0));
        assertEquals("56%", MetricsDashboard.percent(0.5649));
        assertEquals("100%", MetricsDashboard.percent(1));
    }

    @Test
    public void nothingToShowIsADash() {
        assertEquals("—", MetricsDashboard.percent(Double.NaN));
        assertEquals("—", MetricsDashboard.number("%.1f s", Double.NaN));
    }

    @Test
    public void inThePhonesFormat() {
        assertEquals("2.5 s", MetricsDashboard.number("%.1f s", 2.46));
        Locale.setDefault(Locale.GERMANY);
        assertEquals("2,5 s", MetricsDashboard.number("%.1f s", 2.46));
    }
}
