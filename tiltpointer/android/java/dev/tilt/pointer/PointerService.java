package dev.tilt.pointer;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.GestureDescription.StrokeDescription;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.media.AudioManager;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.RoundedCorner;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/** 접근성 서비스: 재부팅해도 시스템이 알아서 다시 켜 준다. 화면 내용은 읽지 않는다. */
public final class PointerService extends AccessibilityService implements DisplayManager.DisplayListener {
    private static final int MENU = 1;
    private final DrawView[] views = new DrawView[7];
    private WindowManager wm;
    private DisplayManager dm;
    private StrokeDescription held;
    private GestureDescription.Builder batch;

    @Override protected void onServiceConnected() {
        Core.start(this);
        wm = getSystemService(WindowManager.class);
        dm = getSystemService(DisplayManager.class);
        Core.service = this;
        dm.registerDisplayListener(this, null);
        Core.connect(true);
        screen();
        CoverWidget.refresh(this);
    }

    @Override public boolean onUnbind(Intent i) {
        if (Core.service == this) {
            Core.connect(false);
            dm.unregisterDisplayListener(this);
            for (int k = 1; k < views.length; k++) close(k);
            Core.service = null;
            CoverWidget.refresh(this);
        }
        return false;
    }

    private void screen() {
        Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
        if (d == null) return;
        DisplayMetrics m = new DisplayMetrics();
        d.getRealMetrics(m);
        RoundedCorner c = d.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT);
        Core.screen(d.getState() == Display.STATE_ON, m.widthPixels, m.heightPixels, m.density,
                d.getRotation(), c == null ? 0 : c.getRadius());
    }

    @Override public void onDisplayChanged(int id) { if (id == Display.DEFAULT_DISPLAY) screen(); }
    @Override public void onDisplayAdded(int id) { screen(); }
    @Override public void onDisplayRemoved(int id) { screen(); }
    @Override public void onConfigurationChanged(Configuration c) { screen(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    @Override protected boolean onKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k != KeyEvent.KEYCODE_VOLUME_UP && k != KeyEvent.KEYCODE_VOLUME_DOWN) return false;
        return Core.key(k == KeyEvent.KEYCODE_VOLUME_UP, e.getAction() == KeyEvent.ACTION_DOWN, e.getRepeatCount() > 0);
    }

    // ── 창 ──

    void window(int id, int x, int y, int w, int h) {
        DrawView v = views[id];
        if (v == null) {
            int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    | (id == MENU ? WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h, x, y,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.TOP | Gravity.LEFT;
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            p.setFitInsetsTypes(0);
            p.setTitle("TiltPointer" + id);
            if (id == MENU) p.windowAnimations = android.R.style.Animation_Toast;
            v = new DrawView(this, id);
            wm.addView(v, p);
            views[id] = v;
            return;
        }
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) v.getLayoutParams();
        if (p.x == x && p.y == y && p.width == w && p.height == h) return;
        p.x = x; p.y = y; p.width = w; p.height = h;
        wm.updateViewLayout(v, p);
    }

    void close(int id) {
        if (views[id] == null) return;
        wm.removeViewImmediate(views[id]);
        views[id] = null;
    }

    void redraw(int id) { if (views[id] != null) views[id].invalidate(); }

    // ── 손짓 ──

    private static Path line(float x0, float y0, float x1, float y1) {
        Path p = new Path();
        p.moveTo(x0, y0);
        p.lineTo(x1, y1);
        return p;
    }

    /** 볼륨키를 누르는 동안 이어지는 터치 한 조각 */
    void touch(boolean continues, boolean more, float x0, float y0, float x1, float y1, long ms) {
        Path p = line(x0, y0, x1, y1);
        held = continues && held != null ? held.continueStroke(p, 0, ms, more) : new StrokeDescription(p, 0, ms, more);
        GestureResultCallback cb = new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { Core.gestureDone(true); }
            @Override public void onCancelled(GestureDescription g) { Core.gestureDone(false); }
        };
        if (!dispatchGesture(new GestureDescription.Builder().addStroke(held).build(), cb, null)) Core.gestureDone(false);
    }

    void stroke(int at, float x0, float y0, float x1, float y1, long ms) {
        if (batch == null) batch = new GestureDescription.Builder();
        batch.addStroke(new StrokeDescription(line(x0, y0, x1, y1), at, ms));
    }

    void commit() {
        if (batch != null) dispatchGesture(batch.build(), null, null);
        batch = null;
    }

    private static final int[] STREAMS = {AudioManager.STREAM_MUSIC, AudioManager.STREAM_VOICE_CALL,
            AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_ALARM};
    private final int[] kept = new int[STREAMS.length];

    /** 정지를 풀려고 두 키를 꾹 누르는 동안 시스템이 바꾼 음량을 원래대로 돌린다. */
    void keepVolume(boolean restore) {
        AudioManager a = getSystemService(AudioManager.class);
        for (int i = 0; i < STREAMS.length; i++) {
            int now = a.getStreamVolume(STREAMS[i]);
            if (!restore) kept[i] = now;
            else if (now != kept[i]) try {
                a.setStreamVolume(STREAMS[i], kept[i], 0);
            } catch (SecurityException e) { /* 방해 금지 중에는 벨소리를 바꿀 수 없다 */ }
        }
    }

    void volume(int dir) {
        getSystemService(AudioManager.class).adjustSuggestedStreamVolume(
                dir, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
    }
}
