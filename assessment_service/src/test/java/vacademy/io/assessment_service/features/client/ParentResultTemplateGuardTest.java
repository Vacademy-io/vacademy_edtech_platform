package vacademy.io.assessment_service.features.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * An admin_core without parent templates ignores ?audience=PARENT and answers with the learner's
 * (or the DEFAULT) template. That answer must never be used for parents.
 */
class ParentResultTemplateGuardTest {

    private final InternalClientUtils http = mock(InternalClientUtils.class);
    private final AdminCoreServiceClient client = new AdminCoreServiceClient(http, new ObjectMapper());

    private void answer(String body) {
        when(http.makeHmacRequest(any(), eq("GET"), any(), anyString(), isNull())).thenReturn(ResponseEntity.ok(body));
    }

    @Test
    void aLearnerTemplateFromAnOlderAdminCoreIsNotUsedForParents() {
        answer("{\"name\":\"Assessment Result Email\",\"type\":\"EMAIL\",\"level\":\"DEFAULT\",\"content\":\"x\"}");
        assertThat(client.resolveResultTemplate("inst", "as1", "EMAIL", "PARENT")).isNull();
    }

    @Test
    void aParentTemplateIsUsedForParents() {
        answer("{\"name\":\"result_parent\",\"type\":\"WHATSAPP\",\"level\":\"INSTITUTE\",\"audience\":\"PARENT\"}");
        assertThat(client.resolveResultTemplate("inst", "as1", "WHATSAPP", "PARENT")).containsEntry("name", "result_parent");
    }

    @Test
    void theLearnerLookupIsUnchanged() {
        answer("{\"name\":\"Assessment Result Email\",\"type\":\"EMAIL\",\"level\":\"DEFAULT\",\"content\":\"x\"}");
        assertThat(client.resolveResultTemplate("inst", "as1", "EMAIL")).containsEntry("level", "DEFAULT");
    }
}
