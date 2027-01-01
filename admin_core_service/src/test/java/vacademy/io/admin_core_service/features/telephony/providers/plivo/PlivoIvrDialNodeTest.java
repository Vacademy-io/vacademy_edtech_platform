package vacademy.io.admin_core_service.features.telephony.providers.plivo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.w3c.dom.Element;
import vacademy.io.admin_core_service.features.telephony.core.CallbackAgentResolver;
import vacademy.io.admin_core_service.features.telephony.core.UserMobileResolver;
import vacademy.io.admin_core_service.features.telephony.ivr.IvrMenuService;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.IvrNode;
import vacademy.io.admin_core_service.features.telephony.providers.vacademy_ai.VacademyAiAnswerUrls;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * An IVR DIAL node rings a person. Its {@code <Dial>} callbackUrl is the only place Plivo
 * sends the conversation's length (on the hangup event), so it must be the inbound event
 * that reads it: with the outbound {@code dial_callback} an answered call had no duration
 * and was never billed.
 */
@ExtendWith(MockitoExtension.class)
class PlivoIvrDialNodeTest {

    private static final String CORR = "5a7e3c1d-2b4f-4e6a-8c9d-0f1e2d3c4b5a";

    @Mock private IvrMenuService ivrMenuService;
    @Mock private UserMobileResolver userMobileResolver;
    @Mock private VacademyAiAnswerUrls aiAnswerUrls;
    @Mock private CallbackAgentResolver callbackAgents;
    @InjectMocks private PlivoIvrRenderer renderer;

    private IvrNode node;

    @BeforeEach
    void setUp() {
        node = IvrNode.builder().id("node-1").menuId("menu-1").nodeType("DIAL").timeoutSeconds(25).build();
        when(ivrMenuService.dialTargets(node)).thenReturn(List.of("+919800000001"));
        when(ivrMenuService.dialUserIds(node)).thenReturn(List.of());
    }

    private Element dial(boolean record) throws Exception {
        String xml = renderer.render(node, CORR, "inst-1", "+919800000002", record, null);
        return (Element) DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
                .getElementsByTagName("Dial").item(0);
    }

    @Test
    void liveEventsAndTheTalkTimeGoToTheInboundDialCallback() throws Exception {
        String callbackUrl = dial(false).getAttribute("callbackUrl");

        assertThat(callbackUrl).contains("corr=" + CORR).endsWith("&plivoEvent=inbound_dial_callback");
    }

    @Test
    void theActionStillDecidesFallbackThroughDialNext() throws Exception {
        Element dial = dial(true);

        assertThat(dial.getAttribute("action")).contains("/plivo/dial-next?nodeId=node-1&corr=" + CORR + "&hop=0");
        assertThat(dial.getAttribute("timeout")).isEqualTo("25");
        assertThat(dial.getElementsByTagName("Number").item(0).getTextContent()).isEqualTo("919800000001");
    }
}
