package com.stentor.zone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Çal → sus → dinle döngüsü: telefonun kendi sesinin olduğu çerçeveler asla geçerli sayılmamalı. */
public class DutyCycleTest {

    @Test
    public void offModeAlwaysListens() {
        DutyCycle d = new DutyCycle();
        for (int i = 0; i < 100; i++) {
            assertEquals(DutyCycle.Action.NONE, d.step(false));
            assertTrue(d.listening());
        }
    }

    @Test
    public void cycleStartsStopsAndListensAtTheRightFrames() {
        DutyCycle d = new DutyCycle();
        int cycle = DutyCycle.CYCLE;
        for (int k = 0; k < 3 * cycle; k++) {
            DutyCycle.Action a = d.step(true);
            int pos = k % cycle;
            if (pos == 0) assertEquals(DutyCycle.Action.START_SOUND, a);
            else if (pos == Config.PLAY_FRAMES) assertEquals(DutyCycle.Action.STOP_SOUND, a);
            else assertEquals(DutyCycle.Action.NONE, a);
            // Ses çalarken ve koruma süresinde dinleme yok; yalnızca LISTEN penceresinde var.
            assertEquals("pos=" + pos, pos >= Config.PLAY_FRAMES + Config.GUARD_FRAMES, d.listening());
        }
    }

    @Test
    public void validFrameShareMatchesListenWindow() {
        DutyCycle d = new DutyCycle();
        int listening = 0;
        for (int k = 0; k < DutyCycle.CYCLE; k++) {
            d.step(true);
            if (d.listening()) listening++;
        }
        assertEquals(Config.LISTEN_FRAMES, listening);
    }

    @Test
    public void guardAppliesAfterBackupIsTurnedOff() {
        DutyCycle d = new DutyCycle();
        d.step(true);                                         // çalmaya başladı
        assertEquals(DutyCycle.Action.STOP_SOUND, d.step(false));
        assertFalse(d.isOn());
        for (int i = 0; i < Config.GUARD_FRAMES - 1; i++) {
            d.step(false);
            assertFalse("koruma çerçevesi " + i, d.listening());   // ses odada sönüyor
        }
        d.step(false);
        assertTrue(d.listening());
    }

    @Test
    public void guardTimeCoversMeasuredSelfHearingDecay() {
        // Faz 0: kendi alarmı durduktan sonra en geç 500 ms'de sönüyor.
        assertTrue(Config.GUARD_FRAMES * Config.FRAME_MS >= 600);
    }
}
