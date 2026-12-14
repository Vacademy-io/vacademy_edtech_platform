package vacademy.io.auth_service.feature.auth.oauth_handoff;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OAuthHandoffCodeStoreTest {

    @SuppressWarnings("unchecked")
    private static OAuthHandoffCodeStore storeOver(Map<String, String> redis) {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(ops);
        doAnswer(inv -> {
            redis.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.get(anyString())).thenAnswer(inv -> redis.get((String) inv.getArgument(0)));
        when(template.delete(anyString())).thenAnswer(inv -> redis.remove((String) inv.getArgument(0)) != null);
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(template);
        return new OAuthHandoffCodeStore(provider);
    }

    @Test
    void aCodeIsRedeemedOnceAndIsNotStoredInTheClear() {
        Map<String, String> redis = new HashMap<>();
        OAuthHandoffCodeStore store = storeOver(redis);

        String code = store.issue("access-1", "refresh-1").orElseThrow();

        assertThat(code).hasSizeGreaterThanOrEqualTo(43).matches("[A-Za-z0-9_-]+");
        assertThat(redis.keySet()).allSatisfy(k -> assertThat(k).doesNotContain(code));
        assertThat(store.redeem(code)).contains(new OAuthHandoffCodeStore.Tokens("access-1", "refresh-1"));
        assertThat(store.redeem(code)).isEmpty();
        assertThat(redis).isEmpty();
    }

    @Test
    void unknownBlankAndOversizedCodesGetNothing() {
        OAuthHandoffCodeStore store = storeOver(new HashMap<>());
        assertThat(store.redeem("nope")).isEmpty();
        assertThat(store.redeem(null)).isEmpty();
        assertThat(store.redeem(" ")).isEmpty();
        assertThat(store.redeem("x".repeat(500))).isEmpty();
    }

    @Test
    void withoutRedisNoCodeIsIssued() {
        @SuppressWarnings("unchecked")
        ObjectProvider<StringRedisTemplate> none = mock(ObjectProvider.class);
        assertThat(new OAuthHandoffCodeStore(none).issue("a", "r")).isEqualTo(Optional.empty());
    }
}
