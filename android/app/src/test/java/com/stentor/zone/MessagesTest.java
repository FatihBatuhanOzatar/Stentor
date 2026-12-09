package com.stentor.zone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONObject;
import org.junit.Test;

/** Mesajlar hub/messages.py'deki şemalarla birebir aynı olmalı (hub fazla/eksik alanı reddeder). */
public class MessagesTest {

    private static final Set<String> TELEMETRY_KEYS = new HashSet<>(Arrays.asList(
            "seq", "ts", "l1", "l2", "snr1", "snr2", "clip", "valid", "backup"));

    /** JSON nesnesindeki alan adları (Android sürümündeki org.json'da keySet() yok). */
    private static Set<String> keys(JSONObject o) {
        Set<String> keys = new HashSet<>();
        o.keys().forEachRemaining(keys::add);
        return keys;
    }

    @Test
    public void telemetryHasExactlyTheSchemaFields() throws Exception {
        Features f = new Features(-71.5, 44.6, -72.0, 41.0, -120, -50, 0.0);
        JSONObject o = new JSONObject(Messages.telemetry(5, 1765000000000L, f, true, false));
        assertEquals(TELEMETRY_KEYS, keys(o));   // ses ya da başka alan yok
        assertEquals(5, o.getLong("seq"));
        assertEquals(-71.5, o.getDouble("l1"), 0.01);
        assertTrue(o.getBoolean("valid"));
        assertFalse(o.getBoolean("backup"));
    }

    @Test
    public void numbersUseDotDecimalSeparatorOnTurkishLocale() throws Exception {
        java.util.Locale old = java.util.Locale.getDefault();
        java.util.Locale.setDefault(new java.util.Locale("tr", "TR"));   // Türkçe: 3,14 virgüllü yazılır
        try {
            Features f = new Features(-71.25, 44.5, -72.0, 41.0, -120, -50, 0.0);
            assertEquals(-71.25, new JSONObject(Messages.telemetry(1, 1, f, true, true)).getDouble("l1"), 1e-9);
        } finally {
            java.util.Locale.setDefault(old);
        }
    }

    @Test
    public void ackHasExactlyTheSchemaFields() throws Exception {
        JSONObject o = new JSONObject(Messages.ack(99, true, 123));
        assertEquals(new HashSet<>(Arrays.asList("cmd_id", "backup", "ts")), keys(o));
    }

    @Test
    public void commandAndAlarmAreParsed() throws Exception {
        Messages.Command c = Messages.parseCommand(
                "{\"backup\":true,\"session\":1,\"cmd_id\":17,\"reason\":\"sinyal yetersiz\",\"ts\":1}");
        assertTrue(c.backup);
        assertEquals(17, c.cmdId);
        assertEquals(Boolean.TRUE, Messages.parseAlarmActive("{\"active\":true,\"session\":1,\"ts\":1}"));
    }

    @Test
    public void malformedMessagesAreIgnored() throws Exception {
        assertNull(Messages.parseCommand("bozuk"));
        assertNull(Messages.parseCommand("{\"backup\":\"evet\",\"cmd_id\":1,\"reason\":\"\"}"));
        assertNull(Messages.parseAlarmActive("{}"));
    }
}
