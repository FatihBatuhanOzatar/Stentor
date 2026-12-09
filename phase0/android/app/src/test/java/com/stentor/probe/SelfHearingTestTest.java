package com.stentor.probe;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Kendini duyma testinin zamanlama mantığı, sentetik ölçümlerle doğrulanır. */
public class SelfHearingTestTest {

    private static Features frame(double mainLevel, double ownLevel, double clip) {
        return new Features(mainLevel, 30, mainLevel, 30, ownLevel, -30, clip);
    }

    @Test
    public void measuresOwnToneTailAndRecoveryTime() {
        SelfHearingTest test = new SelfHearingTest();
        SelfHearingTest.Action last = null;
        for (int trial = 0; trial < SelfHearingTest.TRIALS; trial++) {
            for (int i = 0; i < SelfHearingTest.BASE; i++) {  // taban: ana ton -40, kendi tonumuz yok
                SelfHearingTest.Action a = test.onFrame(frame(-40, -90, 0));
                assertEquals(i == SelfHearingTest.BASE - 1 ? SelfHearingTest.Action.START_PLAY : SelfHearingTest.Action.NONE, a);
            }
            for (int i = 0; i < SelfHearingTest.PLAY; i++) {  // çalma: kendi tonumuz çok yüksek, %10 kırpılma
                SelfHearingTest.Action a = test.onFrame(frame(-30, -10, 0.1));
                assertEquals(i == SelfHearingTest.PLAY - 1 ? SelfHearingTest.Action.STOP_PLAY : SelfHearingTest.Action.NONE, a);
            }
            for (int i = 0; i < SelfHearingTest.AFTER; i++) {
                double own = i < 4 ? -20 : -90;   // kendi tonumuzun kuyruğu 4 çerçeve (200 ms) sürer
                double main = i < 6 ? -50 : -40;  // ana ton seviyesi 6 çerçeve (300 ms) sonra tabana döner
                last = test.onFrame(frame(main, own, 0));
            }
        }
        assertEquals(SelfHearingTest.Action.DONE, last);
        assertEquals(SelfHearingTest.TRIALS, test.trials.size());
        for (SelfHearingTest.Trial t : test.trials) {
            assertEquals(200, t.ownMs);
            assertEquals(300, t.recMs);
            assertEquals(0.1, t.clipMax, 1e-9);
            assertEquals(10.0, t.playShift, 1e-9);
        }
    }

    @Test
    public void reportsMissingRecoveryWhenMainToneNeverReturns() {
        SelfHearingTest test = new SelfHearingTest();
        int framesPerTrial = SelfHearingTest.BASE + SelfHearingTest.PLAY + SelfHearingTest.AFTER;
        for (int i = 0; i < framesPerTrial; i++) {
            boolean after = i >= SelfHearingTest.BASE + SelfHearingTest.PLAY;
            test.onFrame(frame(after ? -60 : -40, -90, 0));  // durdurduktan sonra ana ton hiç geri gelmiyor
        }
        assertEquals(-1, test.trials.get(0).recMs);
    }
}
