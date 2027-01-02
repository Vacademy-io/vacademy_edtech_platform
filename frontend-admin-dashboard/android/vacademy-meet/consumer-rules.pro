# The app registers VacademyMeetPlugin by class name (R.string.meet_plugin_class), and libwebrtc
# calls into org.webrtc.* from native code. Release builds are not minified today; these keep it
# working if minification is ever turned on.
-keep class io.vacademy.meet.VacademyMeetPlugin { *; }
-keep class org.webrtc.** { *; }
