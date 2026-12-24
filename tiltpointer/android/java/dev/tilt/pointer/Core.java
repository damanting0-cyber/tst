package dev.tilt.pointer;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.Choreographer;

/** Rust 코어(libtiltcore.so)와의 연결. 판단은 전부 Rust가 하고 여기서는 안드로이드 API만 부른다. */
final class Core {
    static native void init(String dir);
    static native void connect(boolean on);
    static native void screen(boolean on, int w, int h, float density, int rotation, int radius);
    static native boolean key(boolean up, boolean down, boolean repeat);
    static native void frame();
    static native void timer();
    static native void gestureDone(boolean ok);
    static native void finger(int id, int phase, float x, float y);
    static native void panel(int w, int h, float density, int l, int t, int r, int b);
    static native void change(int key, int delta);
    static native void update(int kind, int value, String text);
    static native byte[] draw(int id);
    static native byte[] status();

    static final int PANEL = 0;
    static PointerService service;
    static PanelActivity activity;
    private static Context app;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Runnable tick = Core::timer;
    private static final Choreographer.FrameCallback vsync = t -> frame();

    static void start(Context c) {
        if (app != null) return;
        app = c.getApplicationContext();
        System.loadLibrary("tiltcore");
        // 잠금 해제 전(재부팅 직후)에도 읽을 수 있는 저장소
        init(app.createDeviceProtectedStorageContext().getFilesDir().getPath());
    }

    /** Rust가 부른다. 번호는 android.rs의 send()와 짝이다. */
    static void cmd(int op, int i, float a, float b, float c, float d, float ms) {
        PointerService s = service;
        switch (op) {
            case 0: Choreographer.getInstance().postFrameCallback(vsync); return;
            case 1:
                main.removeCallbacks(tick);
                if (ms >= 0) main.postDelayed(tick, (long) Math.ceil(ms));
                return;
            case 4:
                if (i == PANEL) { if (activity != null) activity.view.invalidate(); }
                else if (s != null) s.redraw(i);
                return;
            case 10:
                Vibrator v = app.getSystemService(Vibrator.class);
                v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK));
                return;
            case 12: permission(); return;
            case 15: Updater.check(app); return;
            case 16: Updater.install(app); return;
            case 13:
                open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.getPackageName())));
                return;
        }
        if (s == null) return;
        switch (op) {
            case 2: s.window(i, (int) a, (int) b, (int) c, (int) d); break;
            case 3: s.close(i); break;
            case 5: s.touch((i & 1) != 0, (i & 2) != 0, a, b, c, d, (long) ms); break;
            case 6: s.stroke(i, a, b, c, d, (long) ms); break;
            case 7: s.commit(); break;
            case 8: s.performGlobalAction(i); break;
            case 9: s.volume(i); break;
            case 14: s.keepVolume(i != 0); break;
            case 11: s.startActivity(new Intent(s, PanelActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); break;
        }
    }

    static void open(Intent i) {
        if (activity != null) activity.startActivity(i);
        else app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private static void permission() {
        if (selfEnable(app)) return;
        String me = new ComponentName(app, PointerService.class).flattenToString();
        android.os.Bundle args = new android.os.Bundle();
        args.putString(":settings:fragment_args_key", me);
        open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(":settings:fragment_args_key", me)
                .putExtra(":settings:show_fragment_args", args));
    }

    /** adb로 WRITE_SECURE_SETTINGS를 허용해 둔 경우에만: 꺼진 접근성 서비스를 스스로 다시 켠다. */
    static boolean selfEnable(Context c) {
        if (c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        String me = new ComponentName(c, PointerService.class).flattenToString();
        String key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
        String on = Settings.Secure.getString(c.getContentResolver(), key);
        if (on == null || on.isEmpty()) on = me;
        else if (!(":" + on + ":").contains(":" + me + ":")) on = on + ":" + me;
        Settings.Secure.putString(c.getContentResolver(), key, on);
        Settings.Secure.putInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        return true;
    }
}
