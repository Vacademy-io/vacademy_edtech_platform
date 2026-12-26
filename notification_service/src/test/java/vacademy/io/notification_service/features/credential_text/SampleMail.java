package vacademy.io.notification_service.features.credential_text;

/**
 * The dashboard's sample mail for a new learner, in each language it has one in: the part with the login,
 * from frontend-admin-dashboard/public/locales/&lt;language&gt;/workflowSampleEmailTemplates.json.
 */
enum SampleMail {

    ARABIC("ar", "اسم المستخدم:", "كلمة المرور:", "يرجى تغيير كلمة المرور بعد تسجيل الدخول لأول مرة."),
    ENGLISH("en", "Username:", "Password:", "Please change your password after first login."),
    FRENCH("fr", "Nom d'utilisateur :", "Mot de passe :",
            "Veuillez changer votre mot de passe après votre première connexion."),
    HINDI("hi", "उपयोगकर्ता नाम:", "पासवर्ड:", "पहली बार लॉगिन करने के बाद कृपया अपना पासवर्ड बदलें।"),
    KAZAKH("kk", "Пайдаланушы аты:", "Құпиясөз:", "Алғаш кіргеннен кейін құпиясөзіңізді өзгертіңіз."),
    RUSSIAN("ru", "Имя пользователя:", "Пароль:", "Смените пароль после первого входа.");

    final String language;
    final String usernameLabel;
    final String passwordLabel;
    /** Speaks of a password and shows none. */
    final String note;

    SampleMail(String language, String usernameLabel, String passwordLabel, String note) {
        this.language = language;
        this.usernameLabel = usernameLabel;
        this.passwordLabel = passwordLabel;
        this.note = note;
    }

    /** With the values filled in, as the dashboard lays it out. */
    String html(String password) {
        return """
                <div style="background:#f0f9ff;border-radius:8px;padding:16px 20px;margin:20px 0">
                  <p style="margin:4px 0;color:#1e293b;font-size:14px"><strong>%s</strong> name-1</p>
                  <p style="margin:4px 0;color:#1e293b;font-size:14px"><strong>%s</strong> %s</p>
                  %s
                </div>""".formatted(usernameLabel, passwordLabel, password, noteHtml());
    }

    String noteHtml() {
        return "<p style=\"margin:10px 0 0 0;color:#64748b;font-size:12px\">" + note + "</p>";
    }
}
