package vacademy.io.admin_core_service.features.engagement.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A polite no is not interest. Real engine email replies of December 2026. The first one was handed to a
 * counsellor as interested on 2026-12-30, only because it said "Thank you for the information".
 */
class EngagementPoliteDeclineTest {

    private static boolean interest(String text) {
        return EngagementReplyResponder.showsInterest(text);
    }

    @Test
    void politeDeclinesAreNotInterest() {
        assertFalse(interest("Thank You for the information.\n\nWe have own Software.\n\n\nThank You very much."));
        assertFalse(interest("Hello Vacademy Team, Thank you for reaching out and sharing the details. We already have our "
                + "own in-house platform and systems developed to manage our training operations, student management, "
                + "enquiries, and other institutional activities. At this stage, we are not looking to adopt an external platform."));
        assertFalse(interest("Hello Team Vacademy, Thank you for reaching out and sharing information about Vacademy. We "
                + "appreciate your interest in AspireEd Python Academy. Currently, we already have a dedicated team managing "
                + "our online Python batches, including student enrolments, scheduling, and follow-ups."));
        assertFalse(interest("Hello We appreciate your email and repeated follow ups regarding this. We are not looking "
                + "for any such support platforms. Sending you Christmas cheers and new year wishes. Regards Team Speechify"));
        assertFalse(interest("We don't encourage the checking by such institutions solely based on AI. Our team is "
                + "efficient and we are proud of our team. Thank for your interest. We are not interested. Thanks & Regards"));
        assertFalse(interest("No Sir, Currently We do not Need this Service."));
        assertFalse(interest("Hi Team Vacademy, Thank you for following up. As mentioned previously, we are not looking "
                + "to explore any such opportunities at the moment. Best regards, Team Tutela"));
        assertFalse(interest("Dear Team, Thank you for reaching out. E&ICT Academy, IIT Roorkee, already operates its own "
                + "comprehensive Learning Management System, equipped to manage live programmes."));
        assertFalse(interest("Hi there! We have our in-house service that takes care of this. Thanks"));
        assertFalse(interest("Hi, Thanks for reaching out. Our student portal and live-class setup are built in-house, "
                + "so we\u2019re not looking for an external platform right now. Wishing you the best."));
        assertFalse(interest("Thanks for the details"));
    }

    @Test
    void realInterestStillGoesToACounsellor() {
        assertTrue(interest("Hi Shreyash, Thank you for your email. Could you please share your brochure and featured "
                + "link so that I can evaluate them?"));
        assertTrue(interest("Thanks for following up. Could you please share the pricing details or a link to your "
                + "pricing page? We would like to review the cost before we proceed with a call."));
        assertTrue(interest("Dear Himang, Thank you for reaching out. Please send over detailed information and pricing "
                + "for your solution, specifically outlining how VoomSales integrates with our existing clinic workflows."));
        assertTrue(interest("Dear Team Vacademy, Thank you for reaching out. We are interested in exploring Vacademy's "
                + "platform for Elevon Academy. Before scheduling a demo, kindly share the following details."));
        assertTrue(interest("Hi Shreyash, Thank you for reaching out and sharing the details about Vacademy. We currently "
                + "have our existing processes in place for managing admissions enquiries and parent communication. "
                + "However, we\u2019d be happy to understand more about your platform and explore how it could add value."));
        assertTrue(interest("Hello yes please share your idea."));
        assertTrue(interest("Yes share details."));
        assertTrue(interest("Hi, Will you please contact me on my cell no? Pradeep Bapat 9820530065"));
        assertTrue(interest("Thanks for the details, what are the fees?"));
    }

    @Test
    void aPoliteNoWithAClearAskIsStillInterest() {
        assertTrue(interest("We have our own CRM, but please share your pricing for the AI calling."));
        assertTrue(interest("We already use our own LMS. Please call me tomorrow to discuss the AI calling part."));
    }
}
