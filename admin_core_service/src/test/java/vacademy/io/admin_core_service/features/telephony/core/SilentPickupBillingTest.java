package vacademy.io.admin_core_service.features.telephony.core;

import org.junit.jupiter.api.Test;

import java.sql.Timestamp;

import static org.junit.jupiter.api.Assertions.*;

/** 2026-12-08: a silent pickup (answered, caller never spoke) is charged like any connected call. */
class SilentPickupBillingTest {

    private static final Timestamp NEW = Timestamp.valueOf("2026-12-09 10:00:00");
    private static final Timestamp OLD = Timestamp.valueOf("2026-12-08 00:00:00");

    @Test
    void theBotsNoAnswerWithTalkTimeIsASilentPickup() {
        assertTrue(CallBillingService.isAiSilentPickup("VACADEMY_AI", "no-answer", 4, NEW));
        assertTrue(CallBillingService.isAiSilentPickup("VACADEMY_AI", " No_Answer ", 41, null));
        assertTrue(CallBillingService.isVoiceSilentPickup("VACADEMY_AI", "NO_ANSWER", 4, NEW));
    }

    @Test
    void aPhoneThatRangOutACrashOrAnotherProviderIsNot() {
        assertFalse(CallBillingService.isAiSilentPickup("VACADEMY_AI", "no-answer", 0, NEW));
        assertFalse(CallBillingService.isAiSilentPickup("VACADEMY_AI", "no-answer", null, NEW));
        assertFalse(CallBillingService.isAiSilentPickup("VACADEMY_AI", "failed", 12, NEW));
        assertFalse(CallBillingService.isAiSilentPickup("AAVTAAR", "no-answer", 12, NEW));
        assertFalse(CallBillingService.isVoiceSilentPickup("PLIVO", "NO_ANSWER", 20, NEW));
        assertFalse(CallBillingService.isVoiceSilentPickup("VACADEMY_AI", "NO_ANSWER", 0, NEW));
        assertFalse(CallBillingService.isVoiceSilentPickup("VACADEMY_AI", "BUSY", 5, NEW));
    }

    @Test
    void callsBeforeTheSwitchOnAreNeverBackCharged() {
        assertFalse(CallBillingService.isAiSilentPickup("VACADEMY_AI", "no-answer", 4, OLD));
        assertFalse(CallBillingService.isVoiceSilentPickup("VACADEMY_AI", "NO_ANSWER", 4, OLD));
        assertTrue(CallBillingService.isAiSilentPickup("VACADEMY_AI", "no-answer", 4,
                CallBillingService.SILENT_PICKUP_BILLED_FROM));
    }

    @Test
    void theSqlTwinsCarryTheCutoffWithoutAColon() {
        // A ':' in native SQL reads as a JPA named parameter.
        String ai = CallBillingService.aiSilentPickupSql("r");
        String voice = CallBillingService.voiceSilentPickupSql("");
        for (String sql : new String[]{ai, voice}) {
            assertFalse(sql.contains(":"), sql);
            assertTrue(sql.contains("make_timestamp(2026,12,8,14,38,0)"), sql);
        }
        assertTrue(ai.contains("r.provider = 'VACADEMY_AI'") && ai.contains("'no-answer'"));
        assertTrue(voice.contains("provider_type = 'VACADEMY_AI'") && voice.contains("status = 'NO_ANSWER'"));
    }

    @Test
    void aPlivoTypedLogIsChargedOnlyWithTheBotsSilentPickupReport() {
        // 7% of bot calls (week to 12-08) log as PLIVO, the human trunk too.
        assertFalse(CallBillingService.isVoiceSilentPickup("PLIVO", "NO_ANSWER", 16, NEW));
        assertFalse(CallBillingService.isVoiceSilentPickup("PLIVO", "NO_ANSWER", 16, NEW, false));
        assertTrue(CallBillingService.isVoiceSilentPickup("PLIVO", "NO_ANSWER", 16, NEW, true));
        assertFalse(CallBillingService.isVoiceSilentPickup("PLIVO", "NO_ANSWER", 16, OLD, true));
        assertFalse(CallBillingService.isVoiceSilentPickup("PLIVO", "BUSY", 16, NEW, true));
        String sql = CallBillingService.voiceSilentPickupSql("");
        assertTrue(sql.contains("sp.call_log_id = telephony_call_log.id"), sql);
        assertTrue(CallBillingService.voiceSilentPickupSql("l").contains("sp.call_log_id = l.id"));
    }

    @Test
    void kashisEarlierSilentPickupsAreBackChargedBySqlOnly() {
        for (String sql : new String[]{CallBillingService.aiSilentPickupSql("r"),
                CallBillingService.voiceSilentPickupSql(""), CallBillingService.voiceSilentPickupSql("l")}) {
            assertTrue(sql.contains("institute_id = 'dc98af72-8af4-4b65-9214-06202e87daa3'"
                    + " AND " + (sql.contains("r.created") ? "r." : sql.contains("l.created") ? "l." : "")
                    + "created_at >= make_timestamp(2026,12,1,0,0,0)"), sql);
            assertFalse(sql.contains(":"), sql);
        }
    }
}
