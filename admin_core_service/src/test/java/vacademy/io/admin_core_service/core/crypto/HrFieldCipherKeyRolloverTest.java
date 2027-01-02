package vacademy.io.admin_core_service.core.crypto;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HrFieldCipherKeyRolloverTest {

    private static String key(int fill) {
        byte[] bytes = new byte[32];
        java.util.Arrays.fill(bytes, (byte) fill);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private final HrFieldCipher withoutKey = new HrFieldCipher("");
    private final HrFieldCipher withKey = new HrFieldCipher(key(7));

    @Test
    void aValueStoredBeforeTheKeyWasSetIsStillRead() {
        String older = withoutKey.encryptField("ABCDE1234F");
        assertThat(withKey.decryptField(older)).isEqualTo("ABCDE1234F");
        assertThat(withKey.isCurrent(older)).isFalse();
    }

    @Test
    void aWriteUsesTheConfiguredKeyAndACopyWithoutItCannotReadIt() {
        String stored = withKey.encryptField("ABCDE1234F");
        assertThat(stored).startsWith(HrFieldCipher.ENC_PREFIX);
        assertThat(withKey.isCurrent(stored)).isTrue();
        assertThat(withKey.decryptField(stored)).isEqualTo("ABCDE1234F");
        assertThatThrownBy(() -> withoutKey.decryptField(stored)).isInstanceOf(VacademyException.class);
    }

    @Test
    void aValueOfAnotherKeyIsRefusedNotGuessed() {
        String other = new HrFieldCipher(key(9)).encryptField("ABCDE1234F");
        assertThatThrownBy(() -> withKey.decryptField(other)).isInstanceOf(VacademyException.class);
        assertThatThrownBy(() -> withKey.rollOver(other)).isInstanceOf(VacademyException.class);
    }

    @Test
    void rollOverMakesTheCurrentFormAndKeepsTheValue() {
        String older = withoutKey.encryptField("{\"pf\":\"12\"}");
        String fresh = withKey.rollOver(older);
        assertThat(fresh).isNotEqualTo(older);
        assertThat(withKey.isCurrent(fresh)).isTrue();
        assertThat(withKey.decryptField(fresh)).isEqualTo("{\"pf\":\"12\"}");
        // A value never encrypted at all is encrypted; a current one and an empty one are left alone.
        String plain = withKey.rollOver("9876543210");
        assertThat(withKey.isCurrent(plain)).isTrue();
        assertThat(withKey.decryptField(plain)).isEqualTo("9876543210");
        assertThat(withKey.rollOver(fresh)).isEqualTo(fresh);
        assertThat(withKey.rollOver(null)).isNull();
        assertThat(withKey.isCurrent("")).isTrue();
    }

    @Test
    void withoutAKeyEverythingIsAsBefore() {
        String stored = withoutKey.encryptField("ABCDE1234F");
        assertThat(withoutKey.decryptField(stored)).isEqualTo("ABCDE1234F");
        assertThat(withoutKey.isKeyConfigured()).isFalse();
        assertThat(withoutKey.decryptField("legacy plain")).isEqualTo("legacy plain");
    }

    @Test
    @SuppressWarnings("unchecked")
    void theJobRewritesOnlyOlderValuesAndOnlyIfTheRowStillHoldsThem() {
        String older = withoutKey.encryptField("111122223333");
        String current = withKey.encryptField("444455556666");
        String unreadable = new HrFieldCipher(key(9)).encryptField("777788889999");
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), eq("")))
                .thenReturn(List.of(new String[] { "a", older }, new String[] { "b", current },
                        new String[] { "c", unreadable }));
        when(jdbc.query(anyString(), any(RowMapper.class), eq("c"))).thenReturn(List.of());
        when(jdbc.update(anyString(), any(), eq("a"), eq(older))).thenReturn(1);

        long[] counts = new FieldKeyRolloverJob(jdbc, withKey, "on").rollOver("hr_employee_bank_detail", "account_number");

        assertThat(counts).containsExactly(1, 1, 1);
        verify(jdbc).update(eq("UPDATE hr_employee_bank_detail SET account_number = ? WHERE id = ? AND account_number = ?"),
                any(), eq("a"), eq(older));
        verify(jdbc, never()).update(anyString(), any(), eq("b"), any());
        verify(jdbc, never()).update(anyString(), any(), eq("c"), any());
    }

    @Test
    void theJobDoesNothingWhenOffOrWithoutAKey() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        new FieldKeyRolloverJob(jdbc, withKey, "off").start();
        new FieldKeyRolloverJob(jdbc, withKey, "").start();
        new FieldKeyRolloverJob(jdbc, withoutKey, "on").start();
        org.mockito.Mockito.verifyNoInteractions(jdbc);
    }
}
