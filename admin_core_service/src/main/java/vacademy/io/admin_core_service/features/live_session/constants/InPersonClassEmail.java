package vacademy.io.admin_core_service.features.live_session.constants;

import org.springframework.web.util.HtmlUtils;
import vacademy.io.admin_core_service.features.notification.enums.NotificationEventType;

/**
 * Emails about a class held only in a room. The institute's live-class templates are not used for these:
 * they invite the learner to join a meeting that does not exist.
 */
public final class InPersonClassEmail {

    private InPersonClassEmail() {
    }

    public record Content(String subject, String body) {
    }

    /** @param place the room as text; empty when the class has none. */
    public static Content of(NotificationEventType event, String place) {
        return switch (event) {
            case LIVE_CLASS_BEFORE_LIVE -> content("Your class starts soon - {{SESSION_TITLE}}",
                    "Class starts soon", "<strong>{{SESSION_TITLE}}</strong> starts soon.", place, true);
            case LIVE_CLASS_ON_LIVE -> content("Your class has started - {{SESSION_TITLE}}",
                    "Class started", "<strong>{{SESSION_TITLE}}</strong> has started.", place, true);
            case LIVE_CLASS_ON_EDIT -> content("Class changed - {{SESSION_TITLE}}",
                    "Class changed", "<strong>{{SESSION_TITLE}}</strong> has changed. These are the latest details.",
                    place, true);
            case LIVE_CLASS_DELETE -> content("Class cancelled - {{SESSION_TITLE}}",
                    "Class cancelled", "<strong>{{SESSION_TITLE}}</strong> has been cancelled.", place, false);
            case LIVE_CLASS_ON_REGISTRATION -> content("You're registered - {{SESSION_TITLE}}",
                    "You're registered", "Your place in <strong>{{SESSION_TITLE}}</strong> is booked.", place, true);
            default -> content("New class - {{SESSION_TITLE}}",
                    "New class", "<strong>{{SESSION_TITLE}}</strong> has been scheduled for you.", place, true);
        };
    }

    private static Content content(String subject, String heading, String intro, String place, boolean withButton) {
        String where = place == null || place.isBlank() ? ""
                : "<p style=\"margin:8px 0 0 0; font-size:15px;\"><strong>Where:</strong> "
                        + HtmlUtils.htmlEscape(place) + "</p>";
        return new Content(subject, BODY.replace("[HEADING]", heading).replace("[INTRO]", intro)
                .replace("[WHERE]", where).replace("[BUTTON]", withButton ? BUTTON : ""));
    }

    private static final String BUTTON = """
            <div style="text-align:center; margin:30px 0;">
              <a href="{{LINK}}" target="_blank"
                 style="display:inline-block; padding:12px 24px; background:{{THEME_COLOR}}; color:#fff;
                        font-size:16px; font-weight:bold; text-decoration:none; border-radius:6px;">
                View class details
              </a>
            </div>
            """;

    private static final String BODY = """
            <!DOCTYPE html>
            <html>
              <head>
                <meta charset="UTF-8" />
                <title>[HEADING]</title>
              </head>
              <body style="margin:0; padding:0; background-color:#f5f5f5; font-family: Arial, sans-serif;">
                <table role="presentation" style="width:100%; border-collapse:collapse; background-color:#f5f5f5; padding:40px 0;">
                  <tr>
                    <td align="center">
                      <table role="presentation" style="width:600px; max-width:100%; background:#ffffff; border-radius:10px; overflow:hidden;">
                        <tr>
                          <td style="background:{{THEME_COLOR}}; padding:20px; text-align:center; color:#fff;">
                            <h1 style="margin:0; font-size:24px;">[HEADING]</h1>
                          </td>
                        </tr>
                        <tr>
                          <td style="padding:30px; color:#333;">
                            <p style="font-size:16px;">Hi <strong>{{NAME}}</strong>,</p>
                            <p style="font-size:16px; line-height:1.6;">[INTRO]</p>
                            <div style="margin:20px 0; padding:15px; background:#fafafa; border:1px solid #e5e5e5; border-radius:6px;">
                              <p style="margin:0; font-size:15px;"><strong>When:</strong> {{DATE}}, {{TIME}}</p>
                              [WHERE]
                            </div>
                            [BUTTON]
                            <p style="font-size:15px; line-height:1.6; margin-top:20px;">
                              Best regards,<br/>
                              <strong>{{INSTITUTE_NAME}}</strong>
                            </p>
                          </td>
                        </tr>
                        <tr>
                          <td style="background:#fafafa; text-align:center; padding:15px; font-size:12px; color:#777;">
                            © {{YEAR}} {{INSTITUTE_NAME}}. All rights reserved.
                          </td>
                        </tr>
                      </table>
                    </td>
                  </tr>
                </table>
              </body>
            </html>
            """;
}
