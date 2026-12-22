package vacademy.io.common.auth.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * user_session rows took the IP and User-Agent of whichever request came first, and for most
 * logins that was admin-core calling auth-service from 10.42.x.x as "Java/17". Only a request
 * from the learner's own browser or app may set them.
 */
class UserActivityTrackingLearnerDeviceTest {

    private static final String CHROME = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    @Test
    void aBrowserOnAPublicIpIsTheLearnersDevice() {
        assertTrue(UserActivityTrackingService.isLearnerDevice("49.36.112.4", CHROME));
        assertTrue(UserActivityTrackingService.isLearnerDevice("2405:201:1234::1", CHROME));
    }

    @Test
    void ourOwnServicesAndPrivateAddressesAreNot() {
        assertFalse(UserActivityTrackingService.isLearnerDevice("10.42.3.17", "Java/17.0.21.1"));
        assertFalse(UserActivityTrackingService.isLearnerDevice("49.36.112.4", "Java/17.0.21.1"));
        assertFalse(UserActivityTrackingService.isLearnerDevice("10.42.3.17", CHROME));
        assertFalse(UserActivityTrackingService.isLearnerDevice("172.16.0.4", CHROME));
        assertFalse(UserActivityTrackingService.isLearnerDevice("100.64.0.1", CHROME));
        assertFalse(UserActivityTrackingService.isLearnerDevice("127.0.0.1", CHROME));
        assertFalse(UserActivityTrackingService.isLearnerDevice(null, CHROME));
        assertFalse(UserActivityTrackingService.isLearnerDevice("49.36.112.4", null));
        assertFalse(UserActivityTrackingService.isLearnerDevice("not-an-ip", CHROME));
        // Hex-only text is a hostname to InetAddress (a DNS lookup): never treated as an IP.
        assertFalse(UserActivityTrackingService.isLearnerDevice("cafe", CHROME));
        assertFalse(UserActivityTrackingService.isLearnerDevice("deadbeef.cafe", CHROME));
    }

    @Test
    void anAndroidAppUsingOkhttpIsStillALearnerDevice() {
        assertTrue(UserActivityTrackingService.isLearnerDevice("49.36.112.4", "okhttp/4.12.0"));
    }
}
