package io.vacademy.meet;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.util.Log;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The teacher's live class (BBB HTML5 client) inside the app, full screen, looking exactly like BBB.
 *
 * Tablet browsers cannot share the screen (no getDisplayMedia), and neither can this WebView, so
 * BBB hides its own screen-share button here. The app puts one back into BBB's action bar, next to
 * the camera button (res/raw/vacademy_meet_toolbar.js); a tap comes back through the
 * VacademyMeetNative JS bridge and the share itself runs natively: MediaProjection → WebRTC →
 * bbb-webrtc-sfu, in MeetService. The page keeps doing everything else exactly as in a browser.
 *
 * Leaving the class with BBB's own Leave (the page navigates away from the class) or with Back
 * closes this screen and returns to the app.
 *
 * Unlike the rest of the app (PrivacyScreen), this window is not FLAG_SECURE, so a share shows the
 * class screen too instead of a black frame; see onCreate.
 */
public class MeetActivity extends AppCompatActivity implements ShareState.Listener {

    static final String EXTRA_URL = "io.vacademy.meet.URL";
    /** PiP window buttons → this activity (sent only within the app, received by a non-exported receiver). */
    private static final String ACTION_PIP_CONTROL = "io.vacademy.meet.PIP_CONTROL";
    private static final String EXTRA_CONTROL = "control";

    private static final int PERMISSION_REQUEST_CODE = 4201;
    private static final int COLOR_BACKGROUND = 0xFF111827;
    /** Dialog main action (Meet blue), Leave (Meet red), and text buttons on a dark dialog. */
    private static final int COLOR_ACTION = 0xFF1A73E8;
    private static final int COLOR_LEAVE = 0xFFD93025;
    private static final int COLOR_LINK_DARK = 0xFF8AB4F8;
    private static final int COLOR_BUTTON = 0xFF2563EB;
    private static final String TAG = "VacademyMeet";
    /**
     * Reads the teacher's class state from the BBB page: the session (BBB keeps it in sessionStorage
     * as JSON under a "BBB_" prefix) and whether they are the presenter.
     *
     * Presenter matters: bbb-webrtc-sfu asks akka-apps for permission, and akka EJECTS a non-presenter
     * who tries to share. The toolbar script decides from presenter-only BBB markup (see
     * vacademy_meet_toolbar.js); when it cannot tell, the answer is "not presenter", which costs the
     * teacher one more tap, never a lost class.
     */
    /**
     * Runs before BBB's client starts (document start, class hosts only). Turns on BBB's own chat
     * pop-up alerts ("<name>: …" toasts while the chat panel is closed) for the teacher, unless they
     * already chose otherwise in BBB's settings. BBB keeps changed user settings in sessionStorage
     * ("BBB_changed_settings_application", JSON); nothing changes on the server or for students.
     */
    private static final String BBB_PREFERENCES_JS =
        "(function(){try{var k='BBB_changed_settings_application';" +
        "var v=JSON.parse(sessionStorage.getItem(k)||'{}')||{};" +
        "if(typeof v!=='object')v={};" +
        "if(v.chatPushAlerts===undefined){v.chatPushAlerts=true;sessionStorage.setItem(k,JSON.stringify(v));}" +
        "}catch(e){}})();";

    private static final String READ_CLASS_JS =
        "(function(){try{" +
        "var s=function(k){var v=sessionStorage.getItem('BBB_'+k);if(v==null)return '';try{return JSON.parse(v)||'';}catch(e){return v;}};" +
        "return JSON.stringify({" +
        "sessionToken:String(s('sessionToken')||new URLSearchParams(location.search).get('sessionToken')||'')," +
        "userId:String(s('userID')||''),userName:String(s('fullname')||'')," +
        "presenter:!!(window.__vacademyMeet&&window.__vacademyMeet.isPresenter())});" +
        "}catch(e){return '{}';}})()";

    private WebView webView;
    private View errorView;
    private FrameLayout contentRoot;
    /** PiP while sharing: the shared picture, under the (then transparent) class page. */
    @Nullable
    private org.webrtc.SurfaceViewRenderer preview;
    @Nullable
    private ShareState.Preview previewSource;
    private boolean documentStartScriptAdded;
    /** res/raw/vacademy_meet_toolbar.js, read once. */
    private static String toolbarScript;
    private String meetingUrl;
    /** The top-level URL being loaded, to tell its failures from those of a page's resources. */
    private String mainFrameUrl;
    /** Host the class runs on: the one we opened, or where its own opening redirects landed. */
    private String meetingHost;
    private int meetingPort;
    private boolean firstPageFinished;
    /** BBB session token from the join redirect (/html5client/join?sessionToken=…), and its host. */
    private String sessionToken;
    private String sessionHost;
    /** From the page at the moment Share was tapped. */
    private String pageUserId;
    private String pageUserName;
    /** Mic / camera state as BBB shows it ("on" | "off" | "none"), for the PiP buttons. */
    private String pipMic = "none";
    private String pipCamera = "none";
    private boolean pipReceiverRegistered;
    private final android.content.BroadcastReceiver pipControlReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context context, Intent intent) {
            onPipControl(intent.getStringExtra(EXTRA_CONTROL));
        }
    };
    private PermissionRequest pendingPermission;
    private AlertDialog leaveDialog;
    private boolean notificationPermissionAsked;
    /** The share sheet's "Share device audio" choice, for the share being started. */
    private boolean pendingShareAudio = true;
    private ActivityResultLauncher<Intent> screenCaptureLauncher;
    private ActivityResultLauncher<String> notificationPermissionLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        meetingUrl = getIntent().getStringExtra(EXTRA_URL);
        Uri uri = MeetHosts.parseHttps(meetingUrl);
        if (uri == null || !MeetHosts.isAllowed(this, uri)) {
            finish();
            return;
        }
        rememberMeetingHost(uri);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // NOT FLAG_SECURE (unlike the rest of the app): while the teacher shares, students must see
        // whatever is on the teacher's screen, including this class screen and its PiP window. A
        // secure window would reach them as a black frame and look like a broken share. There is no
        // video loop: the teacher's own share area shows a "You are sharing" note (toolbar script).
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView()).setAppearanceLightStatusBars(false);

        screenCaptureLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> onScreenCaptureResult(result.getResultCode(), result.getData())
        );
        // Without the notification permission the share still works; Android just hides the
        // "Stop sharing" notification, so the answer does not matter here.
        notificationPermissionLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(),
            granted -> launchScreenCapture()
        );

        setContentView(buildContent());
        configureWebView();
        getOnBackPressedDispatcher().addCallback(
            this,
            new OnBackPressedCallback(true) {
                @Override
                public void handleOnBackPressed() {
                    confirmLeave();
                }
            }
        );
        ShareState.addListener(this);
        ContextCompat.registerReceiver(this, pipControlReceiver, new android.content.IntentFilter(ACTION_PIP_CONTROL), ContextCompat.RECEIVER_NOT_EXPORTED);
        pipReceiverRegistered = true;
        webView.loadUrl(meetingUrl);
        // Re-derive the PiP shape whenever the layout changes (rotation, split screen).
        webView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updatePictureInPictureParams());
    }

    // --- picture-in-picture ------------------------------------------------------------------------

    private boolean supportsPictureInPicture() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    /**
     * Same shape as the class on screen (within Android's 1:2.39 … 2.39:1 PiP limits). On Android 12+
     * the class also shrinks into PiP by itself when the teacher swipes home or switches apps.
     */
    private android.app.PictureInPictureParams buildPictureInPictureParams() {
        // The PiP window shows one live area of the class (see setPip in the toolbar script): 16:9 on
        // a landscape screen (cameras, shares and slides are landscape), 3:4 on a portrait one.
        boolean landscape = webView != null && webView.getWidth() > webView.getHeight();
        android.util.Rational aspect = landscape ? new android.util.Rational(16, 9) : new android.util.Rational(3, 4);
        android.app.PictureInPictureParams.Builder builder = new android.app.PictureInPictureParams.Builder().setAspectRatio(aspect);
        // Google Meet style controls in the PiP window: mic, camera, and stop sharing while sharing.
        List<android.app.RemoteAction> actions = new ArrayList<>();
        if (!"none".equals(pipMic)) {
            boolean on = "on".equals(pipMic);
            actions.add(pipAction(
                on ? R.drawable.vacademy_meet_ic_mic : R.drawable.vacademy_meet_ic_mic_off,
                on ? R.string.vacademy_meet_pip_mute : R.string.vacademy_meet_pip_unmute,
                pipControlIntent("mic", 11)
            ));
        }
        if (!"none".equals(pipCamera)) {
            boolean on = "on".equals(pipCamera);
            actions.add(pipAction(
                on ? R.drawable.vacademy_meet_ic_videocam : R.drawable.vacademy_meet_ic_videocam_off,
                on ? R.string.vacademy_meet_pip_camera_off : R.string.vacademy_meet_pip_camera_on,
                pipControlIntent("camera", 12)
            ));
        }
        if (ShareState.isActive()) {
            actions.add(pipAction(R.drawable.vacademy_meet_ic_stop_share, R.string.vacademy_meet_notification_stop, MeetService.stopSharePendingIntent(this)));
        }
        int max = getMaxNumPictureInPictureActions();
        builder.setActions(actions.size() > max ? actions.subList(0, max) : actions);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(true);
            builder.setSeamlessResizeEnabled(false);
        }
        return builder.build();
    }

    private android.app.RemoteAction pipAction(int icon, int title, android.app.PendingIntent intent) {
        return new android.app.RemoteAction(android.graphics.drawable.Icon.createWithResource(this, icon), getString(title), getString(title), intent);
    }

    private android.app.PendingIntent pipControlIntent(String control, int requestCode) {
        int immutable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? android.app.PendingIntent.FLAG_IMMUTABLE : 0;
        Intent intent = new Intent(ACTION_PIP_CONTROL).setPackage(getPackageName()).putExtra(EXTRA_CONTROL, control);
        return android.app.PendingIntent.getBroadcast(this, requestCode, intent, immutable | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** A PiP window button. Camera ON needs BBB's preview dialog, so that one opens the class first. */
    private void onPipControl(String control) {
        if (webView == null || control == null) return;
        if ("mic".equals(control)) {
            webView.evaluateJavascript("window.__vacademyMeet&&window.__vacademyMeet.toggleMic()", null);
        } else if ("camera".equals(control)) {
            if (!"on".equals(pipCamera) && isInPictureInPictureMode()) {
                startActivity(new Intent(this, MeetActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                webView.postDelayed(() -> {
                    if (webView != null) webView.evaluateJavascript("window.__vacademyMeet&&window.__vacademyMeet.toggleCamera()", null);
                }, 700);
            } else {
                webView.evaluateJavascript("window.__vacademyMeet&&window.__vacademyMeet.toggleCamera()", null);
            }
        }
    }

    private void updatePictureInPictureParams() {
        if (!supportsPictureInPicture() || isFinishing()) return;
        try {
            setPictureInPictureParams(buildPictureInPictureParams());
        } catch (Exception e) {
            Log.w(TAG, "PiP params refused", e);
        }
    }

    /** Android 8–11: no auto-enter, so shrink into PiP when the teacher leaves with Home/Recents. */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!supportsPictureInPicture() || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S || isInPictureInPictureMode()) return;
        try {
            enterPictureInPictureMode(buildPictureInPictureParams());
        } catch (Exception e) {
            Log.w(TAG, "Could not enter PiP", e);
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPictureInPicture, android.content.res.Configuration newConfig) {
        super.onPictureInPictureModeChanged(inPictureInPicture, newConfig);
        // A dialog cannot show inside the small window.
        if (inPictureInPicture && leaveDialog != null) leaveDialog.dismiss();
        if (webView != null) {
            webView.evaluateJavascript("window.__vacademyMeet&&window.__vacademyMeet.setPip(" + inPictureInPicture + ")", null);
        }
        updatePreview();
    }

    // --- PiP preview of the share ----------------------------------------------------------------

    /**
     * In the small window while sharing, the shared picture fills it (Meet / Chrome style). It is a
     * native view UNDER the class page, which turns transparent, so BBB's chat pop-ups and the
     * "Presenting" badge stay on top. Device-only: it copies frames already captured for the class.
     */
    private void updatePreview() {
        boolean want = isInPictureInPictureMode() && ShareState.get() == ShareState.Status.LIVE && ShareState.preview() != null;
        if (want == (preview != null)) return;
        if (want) showPreview();
        else hidePreview();
    }

    private void showPreview() {
        ShareState.Preview source = ShareState.preview();
        org.webrtc.EglBase.Context egl = source == null ? null : source.eglContext();
        if (egl == null || contentRoot == null || webView == null) return;
        org.webrtc.SurfaceViewRenderer view = new org.webrtc.SurfaceViewRenderer(this);
        // Secure: when the WHOLE screen is shared this window is in the picture too. A secure view
        // shows as a dark box to the class instead of an endless window-in-window tunnel, which
        // would also keep the encoder busy on a still screen.
        view.setSecure(true);
        try {
            view.init(egl, null);
        } catch (RuntimeException e) {
            Log.w(TAG, "PiP preview unavailable", e);
            return;
        }
        view.setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FIT);
        view.setEnableHardwareScaler(true);
        contentRoot.addView(view, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        webView.setBackgroundColor(Color.TRANSPARENT);
        preview = view;
        previewSource = source;
        source.setPreviewSink(view);
        webView.evaluateJavascript("window.__vacademyMeet&&window.__vacademyMeet.setPreview&&window.__vacademyMeet.setPreview(true)", null);
    }

    private void hidePreview() {
        if (previewSource != null) previewSource.setPreviewSink(null);
        previewSource = null;
        if (preview != null) {
            org.webrtc.SurfaceViewRenderer view = preview;
            preview = null;
            if (contentRoot != null) contentRoot.removeView(view);
            view.release();
        }
        if (webView != null) {
            webView.setBackgroundColor(Color.WHITE); // WebView's default
            webView.evaluateJavascript("window.__vacademyMeet&&window.__vacademyMeet.setPreview&&window.__vacademyMeet.setPreview(false)", null);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String url = intent.getStringExtra(EXTRA_URL);
        Uri uri = MeetHosts.parseHttps(url);
        if (webView == null || uri == null || !MeetHosts.isAllowed(this, uri) || url.equals(meetingUrl)) return;
        // Another class was started from the app; a running share belongs to the previous one.
        MeetService.stopShare(this);
        setIntent(intent);
        meetingUrl = url;
        rememberMeetingHost(uri);
        firstPageFinished = false;
        sessionToken = null;
        sessionHost = null;
        errorView.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        webView.loadUrl(url);
    }

    @Override
    protected void onDestroy() {
        ShareState.removeListener(this);
        if (pipReceiverRegistered) {
            unregisterReceiver(pipControlReceiver);
            pipReceiverRegistered = false;
        }
        if (leaveDialog != null) leaveDialog.dismiss();
        denyPendingPermission();
        // Leaving the class page leaves the class, and a share without its class makes no sense.
        MeetService.stopClass(this);
        hidePreview();
        destroyWebView();
        super.onDestroy();
    }

    // --- layout --------------------------------------------------------------------------------

    private View buildContent() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        contentRoot = root;
        webView = new WebView(this);
        root.addView(webView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        errorView = buildErrorView();
        errorView.setVisibility(View.GONE);
        root.addView(errorView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Edge to edge on every Android version: the class sits below the status bar / cutout and
        // above the navigation bar and the keyboard (chat typing).
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsetsCompat.CONSUMED;
        });
        return root;
    }

    private View buildErrorView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(COLOR_BACKGROUND);
        box.setPadding(dp(32), dp(32), dp(32), dp(32));

        TextView message = new TextView(this);
        message.setText(R.string.vacademy_meet_load_error);
        message.setTextColor(Color.WHITE);
        message.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        message.setGravity(Gravity.CENTER);
        box.addView(message);

        Button retry = pillButton(R.string.vacademy_meet_retry, COLOR_BUTTON);
        retry.setOnClickListener(view -> {
            if (webView == null) return;
            errorView.setVisibility(View.GONE);
            webView.setVisibility(View.VISIBLE);
            webView.loadUrl(meetingUrl);
        });
        LinearLayout.LayoutParams params = buttonParams();
        params.topMargin = dp(20);
        box.addView(retry, params);
        return box;
    }

    private Button pillButton(int textRes, int color) {
        Button button = new Button(this);
        button.setText(textRes);
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(14), dp(8), dp(14), dp(8));
        button.setStateListAnimator(null);
        button.setBackground(pill(color));
        return button;
    }

    private GradientDrawable pill(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(18));
        return drawable;
    }

    private LinearLayout.LayoutParams buttonParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        params.leftMargin = dp(8);
        return params;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    @Override
    public void onShareState(ShareState.Status status, @Nullable String error) {
        pushShareState(status);
        updatePictureInPictureParams(); // adds / removes the PiP "Stop sharing" control
        updatePreview();
        if (error != null && !error.isEmpty()) Toast.makeText(this, error, Toast.LENGTH_LONG).show();
    }

    /** Keeps the toolbar button's icon in step with the share. */
    private void pushShareState(ShareState.Status status) {
        if (webView == null) return;
        String value = status == ShareState.Status.LIVE ? "live" : status == ShareState.Status.STARTING ? "starting" : "idle";
        String audio = ShareState.audio().name().toLowerCase(java.util.Locale.ROOT); // none | on | muted
        webView.evaluateJavascript("window.__vacademyMeet&&window.__vacademyMeet.setShareState('" + value + "','" + audio + "')", null);
    }

    private void confirmLeave() {
        if (leaveDialog != null && leaveDialog.isShowing()) return;
        leaveDialog = new AlertDialog.Builder(this)
            .setTitle(R.string.vacademy_meet_leave_title)
            .setMessage(ShareState.isActive() ? R.string.vacademy_meet_leave_message_sharing : R.string.vacademy_meet_leave_message)
            .setPositiveButton(R.string.vacademy_meet_leave_confirm, (dialog, which) -> finish())
            .setNegativeButton(R.string.vacademy_meet_stay, null)
            .show();
        styleDialogButtons(leaveDialog, COLOR_LEAVE);
    }

    /**
     * Meet-style dialog buttons: the main action as a filled pill with white text, the other as
     * plain text. The theme's default (pale teal text on a grey dialog in dark mode) was hard to see.
     */
    private void styleDialogButtons(AlertDialog dialog, int mainColor) {
        boolean night = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
            == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        Button main = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (main != null) {
            GradientDrawable fill = new GradientDrawable();
            fill.setColor(mainColor);
            fill.setCornerRadius(dp(20));
            main.setBackground(fill);
            main.setTextColor(Color.WHITE);
            main.setAllCaps(false);
            main.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            main.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            main.setPadding(dp(20), 0, dp(20), 0);
            if (main.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ((ViewGroup.MarginLayoutParams) main.getLayoutParams()).setMarginStart(dp(8));
            }
        }
        Button other = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (other != null) {
            other.setTextColor(night ? COLOR_LINK_DARK : COLOR_ACTION);
            other.setAllCaps(false);
            other.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        }
    }

    // --- screen share ----------------------------------------------------------------------------

    /** The toolbar button, via the JS bridge. */
    private void onShareTapped() {
        if (ShareState.isActive()) {
            MeetService.stopShare(this);
            return;
        }
        Uri current = webView == null ? null : MeetHosts.parseHttps(webView.getUrl());
        if (current == null || !isClassPage(current)) return;
        webView.evaluateJavascript(READ_CLASS_JS, value -> {
            JSONObject page = parsePageState(value);
            Uri pageUri = webView == null ? null : MeetHosts.parseHttps(webView.getUrl());
            String token = page.optString("sessionToken");
            if (!token.isEmpty() && pageUri != null && MeetHosts.isAllowed(this, pageUri)) {
                sessionToken = token;
                sessionHost = pageUri.getHost();
            }
            if (sessionToken == null || sessionHost == null) {
                Toast.makeText(this, R.string.vacademy_meet_join_first, Toast.LENGTH_LONG).show();
                return;
            }
            if (!page.optBoolean("presenter", false)) {
                Toast.makeText(this, R.string.vacademy_meet_not_presenter, Toast.LENGTH_LONG).show();
                return;
            }
            pageUserId = page.optString("userId");
            pageUserName = page.optString("userName");
            showShareSheet();
        });
    }

    /**
     * Like Meet / Chrome: choose whether the device's sound goes along, then Android's own picker
     * asks "entire screen" or "a single app" (and which app).
     */
    private void showShareSheet() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);

        androidx.appcompat.widget.SwitchCompat audio = new androidx.appcompat.widget.SwitchCompat(this);
        audio.setText(R.string.vacademy_meet_sheet_audio);
        audio.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        audio.setChecked(true);
        boolean audioPossible = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
        if (audioPossible) {
            box.addView(audio, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView hint = new TextView(this);
            hint.setText(R.string.vacademy_meet_sheet_audio_hint);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            hint.setAlpha(0.7f);
            box.addView(hint);
        }
        TextView choice = new TextView(this);
        choice.setText(
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ? R.string.vacademy_meet_sheet_choice : R.string.vacademy_meet_sheet_choice_old
        );
        choice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams choiceParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        choiceParams.topMargin = dp(16);
        box.addView(choice, choiceParams);

        AlertDialog sheet = new AlertDialog.Builder(this)
            .setTitle(R.string.vacademy_meet_sheet_title)
            .setView(box)
            .setPositiveButton(R.string.vacademy_meet_sheet_continue, (dialog, which) -> {
                pendingShareAudio = audioPossible && audio.isChecked();
                requestScreenCapture();
            })
            .setNegativeButton(R.string.vacademy_meet_sheet_cancel, null)
            .show();
        styleDialogButtons(sheet, COLOR_ACTION);
    }

    private void requestScreenCapture() {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !notificationPermissionAsked &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionAsked = true;
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        launchScreenCapture();
    }

    private void launchScreenCapture() {
        MediaProjectionManager manager = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            Toast.makeText(this, R.string.vacademy_meet_share_cancelled, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            // Android 14+: let the teacher pick "entire screen" or "a single app" (and which one).
            Intent consent = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                ? manager.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForUserChoice())
                : manager.createScreenCaptureIntent();
            screenCaptureLauncher.launch(consent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.vacademy_meet_share_cancelled, Toast.LENGTH_LONG).show();
        }
    }

    private void onScreenCaptureResult(int resultCode, @Nullable Intent data) {
        if (resultCode != RESULT_OK || data == null || sessionToken == null || sessionHost == null) {
            Toast.makeText(this, R.string.vacademy_meet_share_cancelled, Toast.LENGTH_LONG).show();
            return;
        }
        String cookie = CookieManager.getInstance().getCookie("https://" + sessionHost + "/bigbluebutton/");
        String userAgent = webView != null ? webView.getSettings().getUserAgentString() : null;
        MeetService.startShare(
            this,
            resultCode,
            data,
            new MeetSession(sessionHost, sessionToken, cookie, userAgent, pageUserId, pageUserName),
            pendingShareAudio
        );
    }

    /** evaluateJavascript hands back the JS string as a JSON literal; unwrap, then parse it. */
    private static JSONObject parsePageState(String value) {
        try {
            String json = new JSONArray("[" + value + "]").optString(0, "{}");
            return new JSONObject(json);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** Remembers the BBB session token whenever a class page URL carries one. */
    private void captureSessionToken(String url) {
        Uri uri = MeetHosts.parseHttps(url);
        if (uri == null || !MeetHosts.isAllowed(this, uri)) return;
        String token;
        try {
            token = uri.getQueryParameter("sessionToken");
        } catch (UnsupportedOperationException e) {
            return;
        }
        if (token != null && !token.isEmpty()) {
            sessionToken = token;
            sessionHost = uri.getHost();
        }
    }

    // --- WebView ---------------------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSaveFormData(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setGeolocationEnabled(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        // onCreateWindow keeps its default (no window), so a new-tab link cannot replace the class.
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Same reason as MainActivity: autofill can take the keyboard away from a text field.
            webView.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        }
        // Only taps on the toolbar button come through here, and onShareTapped acts only while the
        // main page is a class page; the share itself still needs the teacher's consent on Android's
        // own screen-capture dialog.
        webView.addJavascriptInterface(new NativeBridge(), "VacademyMeetNative");
        addBbbPreferences();

        webView.setWebViewClient(
            new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    Uri url = request.getUrl();
                    if (request.isForMainFrame()) {
                        if (MeetHosts.parseHttps(url.toString()) == null) return true;
                        if (firstPageFinished && !isClassPage(url)) {
                            // BBB's own Leave / meeting-ended screen sends the page to the logout
                            // URL: the class is over for this teacher, so go back to the app.
                            finish();
                            return true;
                        }
                        if (request.isRedirect() && !firstPageFinished) rememberMeetingHost(url);
                        mainFrameUrl = url.toString();
                        captureSessionToken(mainFrameUrl);
                        return false;
                    }
                    String scheme = url.getScheme();
                    return !(
                        "https".equalsIgnoreCase(scheme) ||
                        "about".equalsIgnoreCase(scheme) ||
                        "blob".equalsIgnoreCase(scheme) ||
                        "data".equalsIgnoreCase(scheme)
                    );
                }

                @Override
                public void onPageStarted(WebView view, String url, Bitmap favicon) {
                    captureSessionToken(url);
                    // Old WebViews without document-start scripts: best effort before BBB reads it.
                    if (!documentStartScriptAdded) {
                        Uri page = MeetHosts.parseHttps(url);
                        if (page != null && isClassPage(page)) view.evaluateJavascript(BBB_PREFERENCES_JS, null);
                    }
                }

                @Override
                public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                    captureSessionToken(url);
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    firstPageFinished = true;
                    captureSessionToken(url);
                    injectToolbar(view, url);
                }

                @Override
                public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                    if (request.isForMainFrame()) showLoadError();
                }

                @Override
                public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                    super.onReceivedSslError(view, handler, error); // Cancels the load.
                    if (error.getUrl().equals(mainFrameUrl)) showLoadError();
                }

                @Override
                public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    // The default kills the whole app. The renderer is gone, so leave the class.
                    if (view == webView) destroyWebView();
                    finish();
                    return true;
                }
            }
        );
        webView.setWebChromeClient(
            new WebChromeClient() {
                @Override
                public void onPermissionRequest(PermissionRequest request) {
                    handlePermissionRequest(request);
                }

                @Override
                public void onPermissionRequestCanceled(PermissionRequest request) {
                    if (request == pendingPermission) pendingPermission = null;
                }
            }
        );
    }

    /** Hides the WebView's own error page, which prints the URL it could not open. */
    private void showLoadError() {
        if (webView == null) return;
        webView.setVisibility(View.INVISIBLE);
        errorView.setVisibility(View.VISIBLE);
    }

    private void destroyWebView() {
        if (webView == null) return;
        WebView dying = webView;
        webView = null;
        if (dying.getParent() instanceof ViewGroup) ((ViewGroup) dying.getParent()).removeView(dying);
        dying.stopLoading();
        dying.destroy();
    }

    /** BBB_PREFERENCES_JS at document start on the class hosts (WebView 87+; otherwise at page start). */
    private void addBbbPreferences() {
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) return;
        java.util.Set<String> origins = new java.util.HashSet<>();
        origins.add("https://" + meetingHost);
        for (String host : new String[] { "meet.vacademy.io", "meet2.vacademy.io" }) {
            if (MeetHosts.isAllowed(this, Uri.parse("https://" + host))) origins.add("https://" + host);
        }
        try {
            androidx.webkit.WebViewCompat.addDocumentStartJavaScript(webView, BBB_PREFERENCES_JS, origins);
            documentStartScriptAdded = true;
        } catch (Exception e) {
            Log.w(TAG, "Document-start script refused", e);
        }
    }

    // --- toolbar button -------------------------------------------------------------------------

    private final class NativeBridge {
        @JavascriptInterface
        public void onShareTapped(boolean presenterHint) {
            // The page re-checks presenter status itself in onShareTapped (READ_CLASS_JS).
            runOnUiThread(MeetActivity.this::onShareTapped);
        }

        /** "Stop sharing" on the sharing bar in the class. */
        @JavascriptInterface
        public void onStopShare() {
            runOnUiThread(() -> MeetService.stopShare(MeetActivity.this));
        }

        /** "Mute audio" / "Unmute audio" on the sharing bar in the class. */
        @JavascriptInterface
        public void onToggleShareAudio() {
            runOnUiThread(() -> MeetService.toggleShareAudio(MeetActivity.this));
        }

        /** BBB's mic / camera state changed: refresh the PiP window's buttons. */
        @JavascriptInterface
        public void onControls(String mic, String camera) {
            runOnUiThread(() -> {
                pipMic = mic == null ? "none" : mic;
                pipCamera = camera == null ? "none" : camera;
                updatePictureInPictureParams();
            });
        }
    }

    /** Adds the Share button to BBB's action bar on class pages, and paints the current state. */
    private void injectToolbar(WebView view, String url) {
        Uri uri = MeetHosts.parseHttps(url);
        if (uri == null || !isClassPage(uri)) return;
        String script = toolbarScript();
        if (script.isEmpty()) return;
        view.evaluateJavascript(script, ignored -> pushShareState(ShareState.get()));
    }

    private String toolbarScript() {
        if (toolbarScript != null) return toolbarScript;
        try (InputStream in = getResources().openRawResource(R.raw.vacademy_meet_toolbar)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int read; (read = in.read(buffer)) != -1; ) out.write(buffer, 0, read);
            toolbarScript = out.toString("UTF-8");
        } catch (Exception e) {
            Log.w(TAG, "Toolbar script unavailable", e);
            toolbarScript = "";
        }
        return toolbarScript;
    }

    /** The class itself (join redirects and the HTML5 client), as opposed to where BBB sends you after. */
    private boolean isClassPage(Uri uri) {
        if (!MeetHosts.isAllowed(this, uri)) return false;
        String path = uri.getPath() == null ? "" : uri.getPath();
        return path.startsWith("/html5client") || path.startsWith("/bigbluebutton/");
    }

    // --- microphone and camera -------------------------------------------------------------------

    private void rememberMeetingHost(Uri uri) {
        meetingHost = uri.getHost();
        meetingPort = MeetHosts.effectivePort(uri);
    }

    /**
     * Grants capture only to the class's own https host, once Android allows it. WebView treats a
     * grant as all or nothing, so any resource we cannot give denies the whole request.
     */
    private void handlePermissionRequest(PermissionRequest request) {
        Uri origin = request.getOrigin();
        boolean ownHost =
            origin != null &&
            "https".equalsIgnoreCase(origin.getScheme()) &&
            meetingHost != null &&
            meetingHost.equalsIgnoreCase(origin.getHost()) &&
            meetingPort == MeetHosts.effectivePort(origin);
        List<String> needed = new ArrayList<>();
        boolean supported = ownHost;
        for (String resource : request.getResources()) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                needed.add(Manifest.permission.RECORD_AUDIO);
            } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) {
                needed.add(Manifest.permission.CAMERA);
            } else {
                supported = false;
            }
        }
        if (!supported || needed.isEmpty()) {
            request.deny();
            return;
        }
        List<String> missing = new ArrayList<>();
        for (String permission : needed) {
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) missing.add(permission);
        }
        if (missing.isEmpty()) {
            grantCapture(request);
            return;
        }
        denyPendingPermission();
        pendingPermission = request;
        ActivityCompat.requestPermissions(this, missing.toArray(new String[0]), PERMISSION_REQUEST_CODE);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != PERMISSION_REQUEST_CODE || pendingPermission == null) return;
        PermissionRequest request = pendingPermission;
        pendingPermission = null;
        boolean allGranted = grantResults.length > 0;
        for (int result : grantResults) {
            if (result != PackageManager.PERMISSION_GRANTED) allGranted = false;
        }
        if (allGranted) {
            grantCapture(request);
        } else {
            request.deny();
        }
    }

    private void grantCapture(PermissionRequest request) {
        request.grant(request.getResources());
        for (String resource : request.getResources()) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                // The teacher is talking: keep the mic alive if they switch to another app.
                MeetService.startClass(this);
                break;
            }
        }
    }

    private void denyPendingPermission() {
        if (pendingPermission == null) return;
        pendingPermission.deny();
        pendingPermission = null;
    }
}
