package dev.omatheusmesmo.qlawkus.brand;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class BrandMarksTest {

    @Test
    void theStatusMarksAreOneFixedPlainUnicodeSet() {
        assertEquals("◐", BrandMarks.WORKING);
        assertEquals("●", BrandMarks.DONE);
        assertEquals("◆", BrandMarks.NEEDS_YOU);
        assertEquals("✕", BrandMarks.FAILED);
        assertEquals("○", BrandMarks.WAITING);
    }

    @Test
    void progressShowsOneSegmentPerStepWhenThereAreFewSteps() {
        assertEquals("▱▱▱▱ 0/4", BrandMarks.progress(0, 4));
        assertEquals("▰▰▱▱ 2/4", BrandMarks.progress(2, 4));
        assertEquals("▰▰▰▰ 4/4", BrandMarks.progress(4, 4));
    }

    @Test
    void progressScalesToTenSegmentsWhenThereAreManySteps() {
        assertEquals("▰▰▱▱▱▱▱▱▱▱ 3/20", BrandMarks.progress(3, 20));
        assertEquals("▰▰▰▰▰▰▰▰▰▰ 20/20", BrandMarks.progress(20, 20));
    }

    @Test
    void progressShowsAtLeastOneSegmentWhenAnyStepIsDone() {
        assertEquals("▰▱▱▱▱▱▱▱▱▱ 1/50", BrandMarks.progress(1, 50));
        assertEquals("▰▱▱▱▱▱▱▱▱▱ 1/100", BrandMarks.progress(1, 100));
    }

    @Test
    void progressNeverShowsAllSegmentsFullBeforeTheLastStep() {
        assertEquals("▰▰▰▰▰▰▰▰▰▱ 49/50", BrandMarks.progress(49, 50));
        assertEquals("▰▰▰▰▰▰▰▰▰▱ 99/100", BrandMarks.progress(99, 100));
    }

    @Test
    void progressWithoutSteps_isEmpty() {
        assertEquals("", BrandMarks.progress(0, 0));
        assertEquals("", BrandMarks.progress(1, -3));
    }

    @Test
    void progressClampsDoneToTheRange() {
        assertEquals("▱▱▱▱ 0/4", BrandMarks.progress(-2, 4));
        assertEquals("▰▰▰▰ 4/4", BrandMarks.progress(9, 4));
    }
}
