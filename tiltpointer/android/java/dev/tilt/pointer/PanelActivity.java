package dev.tilt.pointer;

import android.app.Activity;
import android.graphics.Insets;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.WindowInsets;

/** 설정 화면. 커버화면에서도 전부 바꿀 수 있다. 내용은 Rust(ui.rs)가 그린다. */
public final class PanelActivity extends Activity {
    DrawView view;
    private Insets in = Insets.NONE;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Core.start(this);
        getWindow().setDecorFitsSystemWindows(false);
        view = new DrawView(this, Core.PANEL);
        view.setOnApplyWindowInsetsListener((v, i) -> {
            in = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            layout();
            return i;
        });
        view.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> layout());
        setContentView(view);
    }

    private void layout() {
        if (Core.activity == this && view.getWidth() > 0)
            Core.panel(view.getWidth(), view.getHeight(), getResources().getDisplayMetrics().density,
                    in.left, in.top, in.right, in.bottom);
    }

    @Override protected void onResume() {
        super.onResume();
        Core.activity = this;
        layout();
        Updater.resume(this);
    }

    @Override protected void onPause() {
        super.onPause();
        CoverWidget.refresh(this);
    }

    @Override protected void onStop() {
        super.onStop();
        if (Core.activity == this) {
            Core.activity = null;
            Core.panel(0, 0, 1, 0, 0, 0, 0); // 안 보일 때는 연습용 센서도 끈다
        }
    }

    /** 접근성 권한을 켜기 전에도 연습 탭에서 볼륨 위를 쓸 수 있게. 켠 뒤에는 서비스가 먼저 받는다. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (Core.service == null && e.getKeyCode() == KeyEvent.KEYCODE_VOLUME_UP
                && Core.key(true, e.getAction() == KeyEvent.ACTION_DOWN, e.getRepeatCount() > 0)) return true;
        return super.dispatchKeyEvent(e);
    }
}
