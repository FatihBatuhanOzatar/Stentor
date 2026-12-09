package com.stentor.zone;

import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * MQTT mesaj içerikleri (JSON). Şemalar hub/messages.py ile birebir aynı olmalı:
 * hub fazla/eksik alanlı mesajı reddeder.
 */
final class Messages {
    private Messages() {}

    /** Telemetri: yalnızca skaler ölçümler. Ham ses için alan YOKTUR. */
    static String telemetry(long seq, long ts, Features f, boolean valid, boolean backup) {
        return String.format(Locale.US,
                "{\"seq\":%d,\"ts\":%d,\"l1\":%.2f,\"l2\":%.2f,\"snr1\":%.2f,\"snr2\":%.2f,"
                        + "\"clip\":%.4f,\"valid\":%b,\"backup\":%b}",
                seq, ts, f.l1, f.l2, f.snr1, f.snr2, f.clip, valid, backup);
    }

    /** Onay: komut uygulandı (oynatma başladı/durdu). Sesin duyulduğunun kanıtı değildir. */
    static String ack(long cmdId, boolean backup, long ts) {
        return String.format(Locale.US, "{\"cmd_id\":%d,\"backup\":%b,\"ts\":%d}", cmdId, backup, ts);
    }

    /** Hub komutu. Bozuksa null. */
    static Command parseCommand(String json) {
        try {
            JSONObject o = new JSONObject(json);
            return new Command(o.getBoolean("backup"), o.getLong("cmd_id"), o.getString("reason"));
        } catch (JSONException e) {
            return null;
        }
    }

    /** Merkezi alarm durumu: true/false, bozuksa null. */
    static Boolean parseAlarmActive(String json) {
        try {
            return new JSONObject(json).getBoolean("active");
        } catch (JSONException e) {
            return null;
        }
    }

    static final class Command {
        final boolean backup;
        final long cmdId;
        final String reason;

        Command(boolean backup, long cmdId, String reason) {
            this.backup = backup;
            this.cmdId = cmdId;
            this.reason = reason;
        }
    }
}
