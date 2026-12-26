package dev.ukriu.openfreeform;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.widget.GridView;
import android.widget.TextView;

import com.google.android.material.color.MaterialColors;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;

public final class AlphabetBar extends View {
    private static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ#";
    private final int[] positions = new int[LETTERS.length()];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int primary, normal, onPrimary;
    private GridView grid;
    private TextView bubble;
    private int active = -1;

    public AlphabetBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary);
        normal = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant);
        onPrimary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setFakeBoldText(true);
        reset();
    }

    static int section(String label) {
        String key = Normalizer.normalize(label.trim(), Normalizer.Form.NFD).toUpperCase(Locale.ROOT);
        int i = key.isEmpty() ? -1 : LETTERS.indexOf(key.charAt(0));
        return i < 0 ? LETTERS.length() - 1 : i;
    }

    void bind(GridView grid, TextView bubble) {
        this.grid = grid;
        this.bubble = bubble;
    }

    void reset() {
        Arrays.fill(positions, -1);
        active = -1;
        invalidate();
    }

    void index(int section, int position) {
        if (positions[section] < 0) positions[section] = position;
    }

    void highlight(int section) {
        if (active != section && !isPressed()) {
            active = section;
            invalidate();
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        float step = (float) getHeight() / positions.length;
        float density = getResources().getDisplayMetrics().density;
        int stride = Math.max(1, (int) Math.ceil(13 * density / Math.max(step, 1)));
        paint.setTextSize(Math.min(11 * density, step * stride * .72f));
        float x = getWidth() / 2f;
        for (int i = 0; i < positions.length; i++) {
            if (i % stride != 0) continue;
            float y = step * (i + .5f);
            if (i == active) {
                paint.setColor(primary);
                canvas.drawCircle(x, y, Math.min(10 * density, step * .49f), paint);
            }
            paint.setColor(i == active ? onPrimary : normal);
            if (positions[i] < 0) paint.setAlpha(85);
            canvas.drawText(LETTERS, i, i + 1, x, y - (paint.ascent() + paint.descent()) / 2, paint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                setPressed(true);
                break;
            case MotionEvent.ACTION_MOVE:
                break;
            default:
                setPressed(false);
                bubble.setVisibility(GONE);
                if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
                return true;
        }
        int i = Math.max(0, Math.min(positions.length - 1,
                (int) (event.getY() * positions.length / getHeight())));
        while (i < positions.length - 1 && positions[i] < 0) i++;
        while (i > 0 && positions[i] < 0) i--;
        if (positions[i] < 0) return true;
        active = i;
        bubble.setText(LETTERS.substring(i, i + 1));
        bubble.setVisibility(VISIBLE);
        float size = bubble.getLayoutParams().height;
        bubble.setTranslationY(Math.max(0, Math.min(getHeight() - size, event.getY() - size / 2)));
        grid.setSelection(positions[i]);
        invalidate();
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }
}
