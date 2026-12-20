package com.justepub.reader;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** The list stays mounted underneath, so closing the viewer always returns to the same line. */
final class PictureDialog extends Dialog {
    private final ZoomImage picture;

    PictureDialog(Screen context, Bitmap preview, String description) {
        super(context, android.R.style.Theme_Black_NoTitleBar);
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        window.setWindowAnimations(0);
        FrameLayout root = new FrameLayout(context);
        root.setFitsSystemWindows(true);
        picture = new ZoomImage(context);
        picture.setContentDescription(description);
        root.addView(picture, -1, -1);
        setBitmap(preview);
        Button close = context.button("×", "Close illustration", false);
        close.setTextSize(28);
        close.setBackground(context.rounded(0xdd161918, 24));
        close.setOnClickListener(v -> dismiss());
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                context.dp(48), context.dp(48), Gravity.TOP | Gravity.END);
        params.setMargins(context.dp(8), context.dp(8), context.dp(8), context.dp(8));
        root.addView(close, params);
        setContentView(root);
    }

    void setBitmap(Bitmap bitmap) {
        picture.needsPaper = bitmap.hasAlpha();
        picture.setImageBitmap(bitmap);
        picture.position();
    }

    private static final class ZoomImage extends ImageView {
        final GestureDetector taps;
        final ScaleGestureDetector pinch;
        final Matrix matrix = new Matrix();
        final RectF bounds = new RectF();
        final Paint paper = new Paint();
        boolean needsPaper;
        float zoom = 1, x, y;

        ZoomImage(Context context) {
            super(context);
            setScaleType(ScaleType.MATRIX);
            paper.setColor(Color.WHITE);
            setClickable(true);
            taps = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                    return performClick();
                }
                @Override public boolean onDoubleTap(MotionEvent e) {
                    zoomTo(zoom > 1 ? 1 : 2.5f, e.getX(), e.getY());
                    return true;
                }
                @Override public boolean onScroll(MotionEvent down, MotionEvent move, float dx, float dy) {
                    if (move.getPointerCount() == 1) {
                        x -= dx;
                        y -= dy;
                        position();
                    }
                    return true;
                }
            });
            pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    zoomTo(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                    return true;
                }
            });
        }

        // GestureDetector calls performClick from onSingleTapConfirmed, after ruling out a double tap.
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent event) {
            pinch.onTouchEvent(event);
            taps.onTouchEvent(event);
            return true;
        }

        @Override public boolean performClick() {
            super.performClick();
            zoomTo(zoom > 1 ? 1 : 2.5f, getWidth() / 2f, getHeight() / 2f);
            return true;
        }

        @Override protected void onDraw(Canvas canvas) {
            // Transparent line art needs the same contrast when enlarged as it has in the book.
            if (needsPaper && getDrawable() != null) {
                bounds.set(getDrawable().getBounds());
                matrix.mapRect(bounds);
                canvas.drawRect(bounds, paper);
            }
            super.onDraw(canvas);
        }

        private void zoomTo(float next, float focusX, float focusY) {
            next = Math.max(1, Math.min(6, next));
            float factor = next / zoom;
            x = x * factor + (focusX - getWidth() / 2f) * (1 - factor);
            y = y * factor + (focusY - getHeight() / 2f) * (1 - factor);
            zoom = next;
            position();
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            position();
        }

        void position() {
            if (getDrawable() == null || getWidth() == 0) return;
            float w = getDrawable().getIntrinsicWidth(), h = getDrawable().getIntrinsicHeight();
            float scale = Math.min(getWidth() / w, getHeight() / h) * zoom;
            float left = (getWidth() - w * scale) / 2f;
            float top = (getHeight() - h * scale) / 2f;
            x = left >= 0 ? 0 : Math.max(left, Math.min(-left, x));
            y = top >= 0 ? 0 : Math.max(top, Math.min(-top, y));
            matrix.setScale(scale, scale);
            matrix.postTranslate(left + x, top + y);
            setImageMatrix(matrix);
        }
    }
}
