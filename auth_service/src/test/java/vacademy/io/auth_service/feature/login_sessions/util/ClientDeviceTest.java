package vacademy.io.auth_service.feature.login_sessions.util;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ClientDeviceTest {

    private static final String ANDROID_CHROME = "Mozilla/5.0 (Linux; Android 14; SM-S918B Build/UP1A.231005.007) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 Mobile Safari/537.36";
    private static final String ANDROID_REDUCED = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final String ANDROID_APP = "Mozilla/5.0 (Linux; Android 13; RMX3741 Build/TP1A.220905.001; wv) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.135 Mobile Safari/537.36";
    private static final String IPHONE_SAFARI = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) "
            + "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1";
    private static final String IPHONE_APP = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6_1 like Mac OS X) "
            + "AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148";
    private static final String IPAD = "Mozilla/5.0 (iPad; CPU OS 17_0 like Mac OS X) AppleWebKit/605.1.15 "
            + "(KHTML, like Gecko) CriOS/131.0.6778.73 Mobile/15E148 Safari/604.1";
    private static final String MAC_CHROME = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String WINDOWS_EDGE = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.2903.86";
    private static final String WINDOWS_FIREFOX = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) "
            + "Gecko/20100101 Firefox/133.0";

    @Test
    void androidPhoneShowsModelVersionAndBrowser() {
        ClientDevice.Parsed d = ClientDevice.parse(ANDROID_CHROME);
        assertThat(d.type()).isEqualTo(ClientDevice.MOBILE);
        assertThat(d.name()).isEqualTo("SM-S918B");
        assertThat(d.os()).isEqualTo("Android 14");
        assertThat(d.browser()).isEqualTo("Chrome 131");
        assertThat(d.app()).isFalse();
    }

    @Test
    void reducedAndroidUserAgentHasNoModel() {
        ClientDevice.Parsed d = ClientDevice.parse(ANDROID_REDUCED);
        assertThat(d.name()).isEqualTo("Android phone");
        assertThat(d.os()).isEqualTo("Android 10");
    }

    @Test
    void androidWebViewIsTheApp() {
        ClientDevice.Parsed d = ClientDevice.parse(ANDROID_APP);
        assertThat(d.app()).isTrue();
        assertThat(d.browser()).isEqualTo("App");
        assertThat(d.name()).isEqualTo("RMX3741");
        assertThat(d.os()).isEqualTo("Android 13");
    }

    @Test
    void iphoneSafariAndIphoneApp() {
        ClientDevice.Parsed web = ClientDevice.parse(IPHONE_SAFARI);
        assertThat(web.type()).isEqualTo(ClientDevice.MOBILE);
        assertThat(web.name()).isEqualTo("iPhone");
        assertThat(web.os()).isEqualTo("iOS 18.1");
        assertThat(web.browser()).isEqualTo("Safari 18");
        assertThat(web.app()).isFalse();

        ClientDevice.Parsed app = ClientDevice.parse(IPHONE_APP);
        assertThat(app.app()).isTrue();
        assertThat(app.os()).isEqualTo("iOS 17.6");
    }

    @Test
    void ipadIsATablet() {
        ClientDevice.Parsed d = ClientDevice.parse(IPAD);
        assertThat(d.type()).isEqualTo(ClientDevice.TABLET);
        assertThat(d.name()).isEqualTo("iPad");
        assertThat(d.browser()).isEqualTo("Chrome 131");
    }

    @Test
    void desktops() {
        assertThat(ClientDevice.parse(MAC_CHROME))
                .isEqualTo(new ClientDevice.Parsed(ClientDevice.DESKTOP, "Mac", "macOS", "Chrome 131", false));
        assertThat(ClientDevice.parse(WINDOWS_EDGE).browser()).isEqualTo("Edge 131");
        assertThat(ClientDevice.parse(WINDOWS_EDGE).os()).isEqualTo("Windows 10/11");
        assertThat(ClientDevice.parse(WINDOWS_FIREFOX).browser()).isEqualTo("Firefox 133");
    }

    @Test
    void otherPlatforms() {
        assertThat(ClientDevice.parse("Mozilla/5.0 (iPod touch; CPU iPhone OS 15_8 like Mac OS X) AppleWebKit/605.1.15 "
                + "(KHTML, like Gecko) Version/15.6 Mobile/15E148 Safari/604.1"))
                .isEqualTo(new ClientDevice.Parsed(ClientDevice.MOBILE, "iPod", "iOS 15.8", "Safari 15", false));
        assertThat(ClientDevice.parse("Mozilla/5.0 (X11; CrOS x86_64 14541.0.0) AppleWebKit/537.36 (KHTML, like Gecko) "
                + "Chrome/131.0.0.0 Safari/537.36"))
                .isEqualTo(new ClientDevice.Parsed(ClientDevice.DESKTOP, "Chromebook", "ChromeOS", "Chrome 131", false));
        assertThat(ClientDevice.parse("Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0"))
                .isEqualTo(new ClientDevice.Parsed(ClientDevice.DESKTOP, "Linux PC", "Linux", "Firefox 133", false));
        assertThat(ClientDevice.parse("Mozilla/5.0 (Linux; Android 13; SM-X710) AppleWebKit/537.36 (KHTML, like Gecko) "
                + "Chrome/131.0.0.0 Safari/537.36"))
                .isEqualTo(new ClientDevice.Parsed(ClientDevice.TABLET, "SM-X710", "Android 13", "Chrome 131", false));
        assertThat(ClientDevice.parse("SomeTV/1.0").type()).isEqualTo(ClientDevice.UNKNOWN);
    }

    @Test
    void serviceCallsAndBlanksAreUnknown() {
        assertThat(ClientDevice.parse("Java/17.0.21.1").type()).isEqualTo(ClientDevice.UNKNOWN);
        assertThat(ClientDevice.parse(null).name()).isNull();
        assertThat(ClientDevice.parse("  ").browser()).isNull();
    }

    @Test
    void onlyPublicIpsFromBrowsersAreALearnersDevice() {
        assertThat(ClientDevice.isLearnerDevice("49.36.112.4", MAC_CHROME)).isTrue();
        assertThat(ClientDevice.isLearnerDevice("2405:201:1234::1", ANDROID_CHROME)).isTrue();
        assertThat(ClientDevice.isLearnerDevice("10.42.3.17", "Java/17.0.21.1")).isFalse();
        assertThat(ClientDevice.isLearnerDevice("10.42.3.17", MAC_CHROME)).isFalse();
        assertThat(ClientDevice.isLearnerDevice("49.36.112.4", "Java/17.0.21.1")).isFalse();
        assertThat(ClientDevice.isLearnerDevice("100.64.1.1", MAC_CHROME)).isFalse();
        assertThat(ClientDevice.isLearnerDevice("127.0.0.1", MAC_CHROME)).isFalse();
        assertThat(ClientDevice.isLearnerDevice("fd00::1", MAC_CHROME)).isFalse();
        assertThat(ClientDevice.isLearnerDevice("example.com", MAC_CHROME)).isFalse();
        assertThat(ClientDevice.isLearnerDevice(null, MAC_CHROME)).isFalse();
        // Hex-only text is a hostname to InetAddress (a DNS lookup): never treated as an IP.
        assertThat(ClientDevice.isLearnerDevice("cafe", MAC_CHROME)).isFalse();
        assertThat(ClientDevice.isLearnerDevice("deadbeef.cafe", MAC_CHROME)).isFalse();
        assertThat(ClientDevice.isLearnerDevice("49.36.112.4", "okhttp/4.12.0")).isTrue();
    }

    @Test
    void clientIpPrefersTheFirstForwardedAddress() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.42.0.1");
        assertThat(ClientDevice.clientIp(request)).isEqualTo("10.42.0.1");
        request.addHeader("X-Real-IP", "49.36.0.9");
        assertThat(ClientDevice.clientIp(request)).isEqualTo("49.36.0.9");
        request.addHeader("X-Forwarded-For", "49.36.112.4, 10.42.0.1");
        assertThat(ClientDevice.clientIp(request)).isEqualTo("49.36.112.4");
        assertThat(ClientDevice.clientIp(null)).isNull();
        request.addHeader("CF-Connecting-IP", " 152.58.1.2 ");
        assertThat(ClientDevice.clientIp(request)).isEqualTo("152.58.1.2");
    }
}
