package dev.tilt.pointer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Rust가 만든 그리기 목록(draw.rs)을 캔버스에 그대로 옮긴다. */
final class DrawView extends View {
    private static final Typeface BOLD = Typeface.create("sans-serif-medium", Typeface.BOLD);
    private final int id;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private Bitmap bitmap;

    DrawView(Context c, int id) {
        super(c);
        this.id = id;
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        int phase = a == MotionEvent.ACTION_DOWN ? 0 : a == MotionEvent.ACTION_MOVE ? 1
                : a == MotionEvent.ACTION_UP ? 2 : a == MotionEvent.ACTION_CANCEL ? 3 : -1;
        if (phase >= 0) Core.finger(id, phase, e.getX(), e.getY());
        return true;
    }

    private void style(float stroke, int color) {
        paint.setStyle(stroke > 0 ? Paint.Style.STROKE : Paint.Style.FILL);
        paint.setStrokeWidth(stroke);
        paint.setColor(color);
    }

    @Override protected void onDraw(Canvas c) {
        ByteBuffer b = ByteBuffer.wrap(Core.draw(id)).order(ByteOrder.LITTLE_ENDIAN);
        while (b.hasRemaining()) {
            switch (b.get()) {
                case 1: {
                    float x = b.getFloat(), y = b.getFloat(), w = b.getFloat(), h = b.getFloat(), r = b.getFloat();
                    style(b.getFloat(), b.getInt());
                    c.drawRoundRect(x, y, x + w, y + h, r, r, paint);
                    break;
                }
                case 2: {
                    float x = b.getFloat(), y = b.getFloat(), r = b.getFloat();
                    style(b.getFloat(), b.getInt());
                    c.drawCircle(x, y, r, paint);
                    break;
                }
                case 3: text(c, b); break;
                case 4: icon(c, b); break;
                case 5: {
                    float x = b.getFloat(), y = b.getFloat(), w = b.getFloat(), h = b.getFloat();
                    c.save();
                    c.clipRect(x, y, x + w, y + h);
                    break;
                }
                case 6: c.restore(); break;
                case 7: {
                    float x = b.getFloat(), y = b.getFloat();
                    int n = b.getInt();
                    if (bitmap == null || bitmap.getWidth() != n) bitmap = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
                    int end = b.position() + n * n * 4;
                    bitmap.copyPixelsFromBuffer(b);
                    b.position(end);
                    c.drawBitmap(bitmap, x, y, null);
                    break;
                }
                default: return;
            }
        }
    }

    private void text(Canvas c, ByteBuffer b) {
        float x = b.getFloat(), y = b.getFloat(), size = b.getFloat(), max = b.getFloat();
        style(0, b.getInt());
        int align = b.get();
        paint.setTypeface(b.get() != 0 ? BOLD : Typeface.DEFAULT);
        byte[] raw = new byte[b.getShort() & 0xFFFF];
        b.get(raw);
        String s = new String(raw, StandardCharsets.UTF_8);
        paint.setTextSize(size);
        float w = paint.measureText(s);
        if (w > max) paint.setTextSize(size * max / w);
        paint.setTextAlign(align == 0 ? Paint.Align.LEFT : align == 1 ? Paint.Align.CENTER : Paint.Align.RIGHT);
        c.drawText(s, x, y - (paint.ascent() + paint.descent()) / 2, paint);
    }

    private void icon(Canvas c, ByteBuffer b) {
        style(b.getFloat(), b.getInt());
        path.rewind();
        for (;;) {
            switch (b.get()) {
                case 1: path.moveTo(b.getFloat(), b.getFloat()); break;
                case 2: path.lineTo(b.getFloat(), b.getFloat()); break;
                case 3: path.quadTo(b.getFloat(), b.getFloat(), b.getFloat(), b.getFloat()); break;
                case 4: path.addCircle(b.getFloat(), b.getFloat(), b.getFloat(), Path.Direction.CW); break;
                case 5: path.close(); break;
                default: c.drawPath(path, paint); return;
            }
        }
    }
}
