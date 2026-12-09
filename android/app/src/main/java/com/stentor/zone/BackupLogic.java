package com.stentor.zone;

/**
 * Telefon tarafındaki karar: yedek alarm çalsın mı?
 *
 * Kural basit:
 *   1) Hub'la bağlantı sağlamsa (MQTT bağlı VE hub çevrimiçi) → hub'ın komutuna uy.
 *   2) Bağlantı koptuysa ve bilinen son durumda merkezi alarm AKTİFSE → 5 s bekle, sonra yedek alarmı aç
 *      (fail-safe: "haber alamıyorum" ≠ "alarm bitti").
 *   3) Aksi halde son komutu koru.
 *
 * MQTT iş parçacığı on...() metotlarını, ses iş parçacığı decide()'ı çağırır; bu yüzden synchronized.
 * Android'e bağımlı değildir; zaman parametre olarak verilir ve bilgisayarda test edilir.
 */
final class BackupLogic {

    enum Reason { OFF, HUB_COMMAND, LINK_LOST }

    private boolean connected, hubOnline, alarmActive, hubWantsBackup;
    private long linkLostAt;            // bağlantının koptuğu an; -1 = bağlantı sağlam
    private long commandToAck = -1;     // uygulanıp onaylanacak son komut numarası

    BackupLogic(long now) {
        linkLostAt = now;               // başlangıçta henüz bağlı değiliz
    }

    synchronized void onConnection(boolean connected, long now) {
        this.connected = connected;
        updateLink(now);
    }

    synchronized void onHubStatus(boolean online, long now) {
        hubOnline = online;
        updateLink(now);
    }

    synchronized void onAlarmState(boolean active) {
        alarmActive = active;
    }

    synchronized void onCommand(boolean backup, long cmdId) {
        hubWantsBackup = backup;
        commandToAck = cmdId;
    }

    /** Bu an için karar. Ses iş parçacığı her çerçevede çağırır. */
    synchronized Reason decide(long now) {
        if (linkLostAt >= 0 && alarmActive && now - linkLostAt >= Config.LINK_LOSS_HOLD_MS) {
            return Reason.LINK_LOST;
        }
        return hubWantsBackup ? Reason.HUB_COMMAND : Reason.OFF;
    }

    /** Henüz onaylanmamış komut varsa numarasını verir (bir kez), yoksa -1. */
    synchronized long takeCommandToAck() {
        long id = commandToAck;
        commandToAck = -1;
        return id;
    }

    synchronized boolean linkOk() {
        return linkLostAt < 0;
    }

    synchronized boolean alarmActive() {
        return alarmActive;
    }

    synchronized boolean hubOnline() {
        return hubOnline;
    }

    synchronized boolean connected() {
        return connected;
    }

    private void updateLink(long now) {
        boolean ok = connected && hubOnline;
        if (ok) {
            linkLostAt = -1;
        } else if (linkLostAt < 0) {
            linkLostAt = now;
        }
    }
}
