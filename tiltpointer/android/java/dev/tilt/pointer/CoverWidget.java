package dev.tilt.pointer;

import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.RemoteViews;
import java.nio.charset.StandardCharsets;

/** 갤럭시 Z 플립 커버화면(플렉스 윈도우)용 위젯. */
public final class CoverWidget extends AppWidgetProvider {
    private static final int COVER_DISPLAY = 1;

    @Override public void onReceive(Context c, Intent i) {
        Uri u = i.getData();
        if ("change".equals(i.getAction()) && u != null) {
            Core.start(c);
            String[] v = u.getSchemeSpecificPart().split(",");
            Core.change(Integer.parseInt(v[0]), Integer.parseInt(v[1]));
            refresh(c);
        } else super.onReceive(c, i);
    }

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { refresh(c); }

    static void refresh(Context c) {
        AppWidgetManager m = c.getSystemService(AppWidgetManager.class);
        ComponentName me = new ComponentName(c, CoverWidget.class);
        if (m == null || !c.getSystemService(android.os.UserManager.class).isUserUnlocked()
                || m.getAppWidgetIds(me).length == 0) return;
        Core.start(c);
        String[] s = new String(Core.status(), StandardCharsets.UTF_8).split("\n");
        boolean on = s[0].equals("1");
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.cover);
        v.setTextViewText(R.id.status, s[2]);
        v.setTextViewText(R.id.speed, "속도 " + s[1]);
        v.setTextViewText(R.id.power, on ? "끄기" : "켜기");
        v.setInt(R.id.power, "setBackgroundResource", on ? R.drawable.key : R.drawable.key_on);
        v.setTextColor(R.id.power, c.getColor(on ? R.color.text : R.color.bg));
        v.setOnClickPendingIntent(R.id.power, change(c, "0,0"));
        v.setOnClickPendingIntent(R.id.minus, change(c, "1,-1"));
        v.setOnClickPendingIntent(R.id.plus, change(c, "1,1"));
        Bundle cover = ActivityOptions.makeBasic().setLaunchDisplayId(COVER_DISPLAY).toBundle();
        v.setOnClickPendingIntent(R.id.open, PendingIntent.getActivity(c, 0,
                new Intent(c, PanelActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT, cover));
        m.updateAppWidget(me, v);
    }

    private static PendingIntent change(Context c, String what) {
        return PendingIntent.getBroadcast(c, 0,
                new Intent("change", Uri.fromParts("tilt", what, null), c, CoverWidget.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
