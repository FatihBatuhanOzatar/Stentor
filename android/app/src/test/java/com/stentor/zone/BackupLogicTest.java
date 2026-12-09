package com.stentor.zone;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Telefonun yedek alarm kararı: hub komutu ve bağlantı kaybında fail-safe. */
public class BackupLogicTest {

    /** Bağlı, hub çevrimiçi, alarm durumu verilmiş bir mantık. */
    private static BackupLogic linked(boolean alarmActive) {
        BackupLogic logic = new BackupLogic(0);
        logic.onConnection(true, 0);
        logic.onHubStatus(true, 0);
        logic.onAlarmState(alarmActive);
        return logic;
    }

    @Test
    public void followsHubCommandWhileLinked() {
        BackupLogic logic = linked(true);
        assertEquals(BackupLogic.Reason.OFF, logic.decide(1000));
        logic.onCommand(true, 7);
        assertEquals(BackupLogic.Reason.HUB_COMMAND, logic.decide(1100));
        logic.onCommand(false, 8);
        assertEquals(BackupLogic.Reason.OFF, logic.decide(1200));
    }

    @Test
    public void linkLossDuringActiveAlarmTurnsBackupOnAfterHold() {
        BackupLogic logic = linked(true);
        logic.onConnection(false, 10_000);
        assertEquals(BackupLogic.Reason.OFF, logic.decide(10_000 + Config.LINK_LOSS_HOLD_MS - 1));
        assertEquals(BackupLogic.Reason.LINK_LOST, logic.decide(10_000 + Config.LINK_LOSS_HOLD_MS));
    }

    @Test
    public void hubGoingOfflineCountsAsLinkLoss() {
        BackupLogic logic = linked(true);
        logic.onHubStatus(false, 0);   // hub'ın LWT'si
        assertEquals(BackupLogic.Reason.LINK_LOST, logic.decide(Config.LINK_LOSS_HOLD_MS));
    }

    @Test
    public void linkLossWhileAlarmOffDoesNothing() {
        BackupLogic logic = linked(false);
        logic.onConnection(false, 0);
        assertEquals(BackupLogic.Reason.OFF, logic.decide(60_000));
    }

    @Test
    public void reconnectReturnsControlToHub() {
        BackupLogic logic = linked(true);
        logic.onConnection(false, 0);
        assertEquals(BackupLogic.Reason.LINK_LOST, logic.decide(6000));
        logic.onConnection(true, 7000);
        logic.onCommand(false, 9);   // yeniden bağlanınca retained komut gelir
        assertEquals(BackupLogic.Reason.OFF, logic.decide(7100));
    }

    @Test
    public void neverConnectedAndNoAlarmKnownStaysOff() {
        assertEquals(BackupLogic.Reason.OFF, new BackupLogic(0).decide(60_000));
    }

    @Test
    public void eachCommandIsAcknowledgedOnce() {
        BackupLogic logic = linked(true);
        assertEquals(-1, logic.takeCommandToAck());
        logic.onCommand(true, 42);
        assertEquals(42, logic.takeCommandToAck());
        assertEquals(-1, logic.takeCommandToAck());
    }
}
