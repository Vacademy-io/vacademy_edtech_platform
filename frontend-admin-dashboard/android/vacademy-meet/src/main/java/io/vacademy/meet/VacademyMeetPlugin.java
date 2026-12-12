package io.vacademy.meet;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * JS: {@code VacademyMeet.open({ url })} → {@code { opened, reason? }} (src/native/vacademyMeet.ts).
 *
 * Registered by MainActivity only in flavors with "liveScreenShare" (R.string.meet_plugin_class).
 * Resolving {@code opened: false} is never an error: the caller then opens the join URL in the
 * browser exactly as it did before this plugin existed.
 */
@CapacitorPlugin(name = "VacademyMeet")
public class VacademyMeetPlugin extends Plugin {

    private static final String TAG = "VacademyMeet";

    @PluginMethod
    public void open(PluginCall call) {
        String url = call.getString("url");
        Uri uri = MeetHosts.parseHttps(url);
        if (uri == null) {
            declined(call, "invalid-url");
            return;
        }
        if (!MeetHosts.isAllowed(getContext(), uri)) {
            declined(call, "host-not-allowed");
            return;
        }
        Activity activity = getActivity();
        if (activity == null) {
            declined(call, "no-activity");
            return;
        }
        try {
            Intent intent = new Intent(activity, MeetActivity.class)
                .putExtra(MeetActivity.EXTRA_URL, url)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            activity.startActivity(intent);
        } catch (Exception e) {
            Log.w(TAG, "Could not open the in-app class", e);
            declined(call, "start-failed");
            return;
        }
        JSObject result = new JSObject();
        result.put("opened", true);
        call.resolve(result);
    }

    private static void declined(PluginCall call, String reason) {
        JSObject result = new JSObject();
        result.put("opened", false);
        result.put("reason", reason);
        call.resolve(result);
    }
}
