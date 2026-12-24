package dev.tilt.pointer;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 깃허브에 올라온 새 APK를 받아 설치한다. 서명이 다르면 안드로이드가 설치를 거부한다.
 * 화면에 보여줄 상태는 Core.update(종류, 값, 글자)로 Rust에 넘긴다.
 */
public final class Updater extends BroadcastReceiver {
    static final int LATEST = 1, READY = 2, PROGRESS = 3, INSTALLING = 4, FAILED = 5;
    private static final String REPO = "https://raw.githubusercontent.com/damanting0-cyber/tst/";
    /** 둘 중 더 새로운 쪽을 쓴다. */
    private static final String[] BRANCHES = {"main", "claude/friendly-ptolemy-r1tine"};
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static String source;
    private static long wanted;

    private static void tell(int kind, long value, String text) {
        main.post(() -> Core.update(kind, (int) value, text));
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(20_000);
        c.setUseCaches(false);
        if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
        return c;
    }

    private static long version(Context c) throws Exception {
        return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
    }

    /** version.txt 한 줄: 버전번호 버전이름 */
    static void check(Context c) {
        new Thread(() -> {
            long best = 0;
            String name = "";
            for (String b : BRANCHES) {
                String dir = REPO + b + "/tiltpointer/";
                try (InputStream in = open(dir + "version.txt").getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    copy(in, out, 0);
                    String[] v = out.toString("UTF-8").trim().split("\\s+");
                    long code = Long.parseLong(v[0]);
                    if (code > best) {
                        best = code;
                        name = v[1];
                        source = dir + "tilt-pointer.apk";
                        wanted = code;
                    }
                } catch (Exception e) { /* 없는 브랜치는 건너뛴다 */ }
            }
            try {
                if (best == 0) tell(FAILED, 0, "새 버전을 확인하지 못했어요 · 다시");
                else if (best > version(c)) tell(READY, 0, name);
                else tell(LATEST, 0, "");
            } catch (Exception e) {
                tell(FAILED, 0, "새 버전을 확인하지 못했어요 · 다시");
            }
        }).start();
    }

    private static boolean waiting;

    /** 처음 한 번 '이 앱에서 설치 허용'을 켜고 돌아오면 이어서 설치한다. */
    static void resume(Context c) {
        if (waiting && c.getPackageManager().canRequestPackageInstalls()) {
            tell(PROGRESS, 0, "");
            install(c.getApplicationContext());
        }
    }

    static void install(Context c) {
        waiting = !c.getPackageManager().canRequestPackageInstalls();
        if (waiting) {
            tell(FAILED, 0, "설치 허용을 켜고 돌아와 주세요");
            Core.open(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName())));
            return;
        }
        new Thread(() -> {
            File f = new File(c.getCacheDir(), "update.apk");
            try {
                HttpURLConnection h = open(source);
                try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                    copy(in, out, h.getContentLength());
                }
                PackageInfo p = c.getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
                if (p == null || !p.packageName.equals(c.getPackageName()) || p.getLongVersionCode() != wanted) {
                    // 올린 직후에는 깃허브가 이전 파일을 줄 수 있다
                    tell(FAILED, 0, "아직 준비 중이에요. 잠시 뒤 다시 눌러 주세요");
                    return;
                }
                tell(INSTALLING, 0, "");
                PackageInstaller pi = c.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                sp.setAppPackageName(c.getPackageName());
                sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                int id = pi.createSession(sp);
                try (PackageInstaller.Session s = pi.openSession(id)) {
                    try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite("apk", 0, f.length())) {
                        copy(in, out, 0);
                        s.fsync(out);
                    }
                    s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, Updater.class),
                            PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
                }
            } catch (Exception e) {
                tell(FAILED, 0, "받지 못했어요 · 다시");
            } finally {
                f.delete();
            }
        }).start();
    }

    private static void copy(InputStream in, OutputStream out, int total) throws IOException {
        byte[] b = new byte[16384];
        int n, sum = 0, shown = -1;
        while ((n = in.read(b)) > 0) {
            out.write(b, 0, n);
            sum += n;
            int pct = total > 0 ? sum * 100 / total : -1;
            if (pct / 5 != shown / 5) tell(PROGRESS, shown = pct, "");
        }
    }

    /** 설치 결과. 성공하면 시스템이 앱을 새 버전으로 다시 켜므로 여기까지 오지 않을 수 있다. */
    @Override public void onReceive(Context c, Intent i) {
        Core.start(c);
        int s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (s == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (Core.activity != null) Core.activity.startActivity(ask);
            else c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            tell(FAILED, 0, "확인 창에서 업데이트를 눌러 주세요");
        } else if (s == PackageInstaller.STATUS_SUCCESS) {
            tell(LATEST, 0, "");
        } else {
            tell(FAILED, 0, s == PackageInstaller.STATUS_FAILURE_ABORTED ? "설치를 취소했어요" : "설치하지 못했어요");
        }
    }
}
