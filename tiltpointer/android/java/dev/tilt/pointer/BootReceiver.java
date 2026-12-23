package dev.tilt.pointer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 평소에는 시스템이 서비스를 되살린다. adb 권한을 준 폰에서는 혹시 꺼졌을 때 한 번 더 켠다. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) { Core.selfEnable(c); }
}
