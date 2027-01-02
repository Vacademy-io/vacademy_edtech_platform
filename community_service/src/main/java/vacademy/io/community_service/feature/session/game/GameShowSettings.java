package vacademy.io.community_service.feature.session.game;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/**
 * Game Show settings of a live session: allowed values, defaults and the learner-facing
 * messages. Game Show is opt-in; anything unknown falls back to CLASSIC / the defaults.
 */
public final class GameShowSettings {

    public static final String CLASSIC = "CLASSIC";
    public static final String GAME_SHOW = "GAME_SHOW";

    public static final String DEFAULT_THEME = "prime_time";
    public static final List<String> THEMES = List.of("block_party", "arcade_pop", "prime_time", "boundary_night", "utsav_lights",
            "monsoon_calm", "clarity");

    public static final String STREAK_OFF = "OFF";
    public static final String STREAK_SMALL = "SMALL";
    public static final String STREAK_SPICY = "SPICY";

    public static final int DEFAULT_GET_READY_SECONDS = 3;
    public static final int MAX_GET_READY_SECONDS = 10;

    /**
     * Seconds before the between-questions leaderboard opens by itself: after time's up in
     * Classic, after the answer reveal in Game Show.
     */
    public static final int DEFAULT_LEADERBOARD_AUTO_SECONDS = 5;
    public static final int MAX_LEADERBOARD_AUTO_SECONDS = 30;

    public static final String PHASE_INTRO = "INTRO";
    public static final String PHASE_OPEN = "OPEN";
    public static final String PHASE_CLOSED = "CLOSED";
    public static final String PHASE_REVEALED = "REVEALED";
    public static final String PHASE_PODIUM = "PODIUM";

    /** Learner SSE event name for every Game Show event. */
    public static final String LEARNER_EVENT = "game_event";
    /** Presenter SSE event name for the answered counter. */
    public static final String ANSWER_COUNT_EVENT = "game_answer_count";

    public static final String GAME_OFF = "Game Show mode is off for this session.";
    public static final String GET_READY = "Get ready\u2026 answers open in a moment.";
    public static final String TIMES_UP = "Time's up for this question.";
    public static final String NOT_A_QUESTION = "The current slide is not a question.";
    /** close / reveal sent for a slide the session has already moved away from. */
    public static final String NOT_ON_SCREEN = "This question is no longer on screen.";
    public static final String NOT_LIVE = "Session is not live.";
    public static final String NOT_STARTED = "The game has not started yet.";
    public static final String INVALID_AVATAR = "Choose one of the avatars.";
    public static final String PHOTOS_OFF = "Photo avatars are turned off for this session.";
    public static final String PHOTO_TYPE = "Please upload a JPEG, PNG or WebP photo.";
    public static final String PHOTO_TOO_BIG = "That photo is too big. Please use one under 48 KB.";
    public static final String PHOTO_LIMIT = "You have changed your photo too many times in this session. Please pick an emoji avatar.";
    public static final String PHOTO_STORE_FULL = "No more photos can be added in this session. Please pick an emoji avatar.";
    public static final String LEARNER_NOT_FOUND = "That learner is not in this session.";

    /** Photo avatars: decoded size limit, uploads per participant, and bytes held per session. */
    public static final int MAX_AVATAR_IMAGE_BYTES = 48 * 1024;
    public static final int MAX_AVATAR_UPLOADS = 10;
    public static final long MAX_SESSION_AVATAR_IMAGE_BYTES = 20L * 1024 * 1024;
    /** Widest / tallest photo avatar accepted, in pixels (the learner app sends 128 x 128). */
    public static final int MAX_AVATAR_IMAGE_SIDE = 1024;

    /** Built-in avatar: "{emoji_id}" or "{emoji_id}.{bg_id}". Ids starting img_ are photos. */
    private static final Pattern BUILT_IN_AVATAR = Pattern.compile("^[a-z0-9_]{1,24}(\\.[a-z0-9_]{1,12})?$");
    public static final String IMAGE_AVATAR_PREFIX = "img_";
    private static final Pattern IMAGE_AVATAR = Pattern.compile("^img_[a-z0-9]{12}$");
    /** Built-in avatars a presenter reset picks from. */
    public static final List<String> RESET_AVATARS = List.of("tiger", "elephant", "peacock", "kite", "panda",
            "owl", "dolphin", "parrot", "turtle", "rabbit", "lion", "rocket");

    private GameShowSettings() {
    }

    public static String gameMode(String value) {
        return value != null && GAME_SHOW.equalsIgnoreCase(value.trim()) ? GAME_SHOW : CLASSIC;
    }

    public static String themeId(String value) {
        if (value == null) {
            return DEFAULT_THEME;
        }
        String id = value.trim().toLowerCase(Locale.ROOT);
        return THEMES.contains(id) ? id : DEFAULT_THEME;
    }

    public static String streakMode(String value) {
        if (value == null) {
            return STREAK_SMALL;
        }
        String mode = value.trim().toUpperCase(Locale.ROOT);
        return STREAK_OFF.equals(mode) || STREAK_SPICY.equals(mode) || STREAK_SMALL.equals(mode) ? mode : STREAK_SMALL;
    }

    public static int getReadySeconds(Integer value) {
        if (value == null) {
            return DEFAULT_GET_READY_SECONDS;
        }
        return Math.max(0, Math.min(MAX_GET_READY_SECONDS, value));
    }

    public static int leaderboardAutoSeconds(Integer value) {
        if (value == null) {
            return DEFAULT_LEADERBOARD_AUTO_SECONDS;
        }
        return Math.max(1, Math.min(MAX_LEADERBOARD_AUTO_SECONDS, value));
    }

    public static boolean flag(Boolean value, boolean defaultValue) {
        return value != null ? value : defaultValue;
    }

    /**
     * True for a built-in id like {@code tiger} or {@code tiger.sky}. A photo id (img_...) is
     * never accepted from a client: only the server makes those.
     */
    public static boolean isBuiltInAvatar(String avatar) {
        return avatar != null && BUILT_IN_AVATAR.matcher(avatar).matches()
                && !avatar.startsWith(IMAGE_AVATAR_PREFIX);
    }

    public static boolean isImageAvatar(String avatar) {
        return avatar != null && IMAGE_AVATAR.matcher(avatar).matches();
    }

    /** A random built-in avatar, different from {@code previous} when it was one of the list. */
    public static String randomBuiltInAvatar(String previous) {
        String base = previous != null && previous.contains(".") ? previous.substring(0, previous.indexOf('.'))
                : previous;
        String pick;
        do {
            pick = RESET_AVATARS.get(ThreadLocalRandom.current().nextInt(RESET_AVATARS.size()));
        } while (pick.equals(base));
        return pick;
    }
}
