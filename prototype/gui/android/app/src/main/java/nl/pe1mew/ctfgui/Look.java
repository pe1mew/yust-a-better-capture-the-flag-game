package nl.pe1mew.ctfgui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.widget.TextView;

import nl.pe1mew.ctfgui.engine.Message;

/** Colours and shapes of the design, in the light or the dark theme. */
final class Look {
    private static final String[] LIGHT = {"#ECEFF1", "#C62828", "#1565C0", "#2E7D32", "#F57C00", "#FDD835", "#6A1B9A", "#F48FB1"};
    private static final String[] DARK = {"#141414", "#4F0D0D", "#0B2C5C", "#0F3B16", "#6B3300", "#5A5200", "#33124D", "#6B2A48"};
    static final String[] ANIMALS = {"\uD83E\uDD8A", "\uD83E\uDD89", "\uD83D\uDC38", "\uD83D\uDC2F", "\uD83D\uDC3B", "\uD83D\uDC3A",
            "\uD83D\uDC1D", "\uD83D\uDC30", "\uD83E\uDD85", "\uD83E\uDD94", "\uD83D\uDC3F\uFE0F", "\uD83D\uDC22"};

    final boolean dark;
    private final Context context;
    private final float density;

    Look(Context context, boolean dark) {
        this.context = context;
        this.dark = dark;
        density = context.getResources().getDisplayMetrics().density;
    }

    int dp(float value) {
        return Math.round(value * density);
    }

    /** Background of a team, or grey for 0. */
    int team(int team) {
        return Color.parseColor((dark ? DARK : LIGHT)[team]);
    }

    /** Text on that background. */
    int textOn(int team) {
        if (dark) {
            return Color.parseColor("#C8C8C8");
        }
        return team == 1 || team == 2 || team == 3 || team == 6 ? Color.WHITE : Color.parseColor("#111111");
    }

    int panel() {
        return Color.parseColor(dark ? "#1E1E1E" : "#FFFFFF");
    }

    int panelText() {
        return Color.parseColor(dark ? "#C8C8C8" : "#111111");
    }

    int message(Message.Kind kind) {
        switch (kind) {
            case SUCCESS: return Color.parseColor(dark ? "#12401F" : "#1B7837");
            case WARNING: return Color.parseColor(dark ? "#5C2E00" : "#B45309");
            default: return Color.parseColor(dark ? "#571310" : "#B3261E");
        }
    }

    int messageText() {
        return dark ? Color.parseColor("#C8C8C8") : Color.WHITE;
    }

    /** White edge with a thin dark line outside it, so that it also shows on light colours (G17). */
    Drawable edged(int color) {
        GradientDrawable outside = rounded(Color.parseColor("#111111"), 14);
        GradientDrawable edge = rounded(Color.parseColor(dark ? "#9E9E9E" : "#FFFFFF"), 13);
        GradientDrawable inside = rounded(color, 9);
        LayerDrawable all = new LayerDrawable(new Drawable[]{outside, edge, inside});
        int line = dp(1.5f), white = line + dp(4);
        all.setLayerInset(1, line, line, line, line);
        all.setLayerInset(2, white, white, white, white);
        return all;
    }

    GradientDrawable rounded(int color, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    /** A button that stands out on any background. */
    Drawable button() {
        GradientDrawable shape = rounded(Color.parseColor(dark ? "#2C2C2C" : "#FFFFFF"), 28);
        shape.setStroke(dp(2), Color.parseColor(dark ? "#8A8A8A" : "#111111"));
        return shape;
    }

    Drawable stripes() {
        return new Stripes(Color.parseColor(dark ? "#4D4300" : "#FDD835"), Color.parseColor(dark ? "#4F0D0D" : "#C62828"), dp(26));
    }

    TextView text(CharSequence value, float size, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    TextView bold(CharSequence value, float size, int color) {
        TextView view = text(value, size, color);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private static final class Stripes extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int first, second, width;

        Stripes(int first, int second, int width) {
            this.first = first;
            this.second = second;
            this.width = width;
        }

        @Override
        public void draw(Canvas canvas) {
            int w = getBounds().width(), h = getBounds().height();
            canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            canvas.clipRect(0, 0, w, h);
            canvas.drawColor(first);
            paint.setColor(second);
            for (int x = -h; x < w; x += 2 * width) {
                Path stripe = new Path();
                stripe.moveTo(x, h);
                stripe.lineTo(x + h, 0);
                stripe.lineTo(x + h + width, 0);
                stripe.lineTo(x + width, h);
                stripe.close();
                canvas.drawPath(stripe, paint);
            }
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }
}
