package nl.pe1mew.ctfgui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.method.TransformationMethod;
import android.text.style.ReplacementSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.TextView;

import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;

import nl.pe1mew.ctfgui.engine.Message;

/** Colours and shapes of the design, in the light or the dark theme. */
final class Look {
    private static final String[] LIGHT = {"#ECEFF1", "#C62828", "#1565C0", "#2E7D32", "#F57C00", "#FDD835", "#6A1B9A", "#F48FB1"};
    private static final String[] DARK = {"#141414", "#4F0D0D", "#0B2C5C", "#0F3B16", "#6B3300", "#5A5200", "#33124D", "#6B2A48"};
    /** In the order of the names in strings.xml. */
    private static final int[] ANIMALS = {R.drawable.animal_fox, R.drawable.animal_owl, R.drawable.animal_frog, R.drawable.animal_tiger,
            R.drawable.animal_bear, R.drawable.animal_wolf, R.drawable.animal_bee, R.drawable.animal_rabbit, R.drawable.animal_eagle,
            R.drawable.animal_hedgehog, R.drawable.animal_squirrel, R.drawable.animal_turtle};

    /** In the dark, a large shape gives more light than text does. */
    static final int LARGE = Color.parseColor("#A8A8A8");

    /** The one corner for buttons, rows and panels. Spaces are 4, 8, 16 or 24. */
    static final int CORNER = 14;

    final boolean dark;
    private final Context context;
    private final float density;
    private final Typeface font, boldFont;

    Look(Context context, boolean dark) {
        this.context = context;
        this.dark = dark;
        density = context.getResources().getDisplayMetrics().density;
        font = context.getResources().getFont(R.font.atkinson);
        boldFont = Typeface.create(font, Typeface.BOLD);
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

    /** For what is there, but not chosen. */
    int quiet() {
        return Color.parseColor(dark ? "#9A9A9A" : "#455056");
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
        GradientDrawable outside = rounded(Color.parseColor("#111111"), CORNER);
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

    /** A button on a white or dark panel. Without an outline: the fill sets it apart. */
    void button(TextView view) {
        fill(view, dark ? "#383838" : "#DDE3E7", panelText());
    }

    /** On the colour of a team it is the opposite of the text there, so that it also stands out on yellow. */
    void buttonOnTeam(TextView view, int team) {
        boolean whiteText = textOn(team) == Color.WHITE;
        fill(view, dark ? "#383838" : whiteText ? "#FFFFFF" : "#111111", dark || whiteText ? panelText() : Color.WHITE);
    }

    /** Next to the one large button there may be a quieter one: a shade of the colour of the team. */
    void secondButton(TextView view, int team) {
        fill(view, !dark && textOn(team) != Color.WHITE ? "#1F000000" : "#2E000000", textOn(team));
    }

    /** The same fill, for a row that is a button. */
    Drawable buttonFill() {
        return rounded(Color.parseColor(dark ? "#383838" : "#DDE3E7"), CORNER);
    }

    private void fill(TextView view, String color, int text) {
        view.setBackground(rounded(Color.parseColor(color), CORNER));
        view.setTextColor(text);
    }

    /** A bar that fills from left to right; the supplier gives the part from 0 to 1. */
    Drawable progress(DoubleSupplier part) {
        return progress(part, Color.parseColor(dark ? "#383838" : "#DDE3E7"), quiet());
    }

    /** The same bar on a message, for the time that is left (G18). */
    Drawable timeLeft(DoubleSupplier part) {
        return timeLeft(part, messageText());
    }

    /** And on the colour of a team, until the start (G91). */
    Drawable timeLeft(DoubleSupplier part, int color) {
        return progress(part, Color.argb(70, Color.red(color), Color.green(color), Color.blue(color)), color);
    }

    private Drawable progress(DoubleSupplier part, int empty, int full) {
        Drawable track = rounded(empty, 5), done = rounded(full, 5);
        return new Plain() {
            @Override
            public void draw(Canvas canvas) {
                track.setBounds(getBounds());
                track.draw(canvas);
                int width = (int) Math.round(getBounds().width() * Math.max(0, Math.min(1, part.getAsDouble())));
                if (width > 0) {
                    done.setBounds(getBounds().left, getBounds().top, getBounds().left + Math.max(width, getBounds().height()), getBounds().bottom);
                    done.draw(canvas);
                }
            }
        };
    }

    /** Cuts the upper corners round, also of the stripes. */
    void roundTop(View view) {
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View of, Outline outline) {
                outline.setRoundRect(0, 0, of.getWidth(), of.getHeight() + dp(CORNER), dp(CORNER));
            }
        });
        view.setClipToOutline(true);
    }

    Drawable stripes() {
        return stripes(() -> 0);
    }

    /** Stripes that run on from another view. The shift is how far this one is to the right of it, plus how far below it. */
    Drawable stripes(IntSupplier shift) {
        return new Stripes(shift, Color.parseColor(dark ? "#4D4300" : "#FDD835"), Color.parseColor(dark ? "#4F0D0D" : "#C62828"), dp(26));
    }

    TextView text(CharSequence value, float size, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        write(view);
        view.setTransformationMethod(new PlainZeros());
        return view;
    }

    /** Our font, with digits of the same width: otherwise the clock wobbles. */
    void write(TextView view) {
        view.setTypeface(font);
        view.setFontFeatureSettings("tnum");
    }

    /** Smaller letters if it does not fit, instead of a second line. */
    void oneLine(TextView view, int size) {
        view.setMaxLines(1);
        view.setAutoSizeTextTypeUniformWithConfiguration(12, size, 1, TypedValue.COMPLEX_UNIT_SP);
    }

    TextView bold(CharSequence value, float size, int color) {
        TextView view = text(value, size, color);
        view.setTypeface(boldFont);
        return view;
    }

    /** An animal as a character in a text: as large as the text, and in its colour. */
    CharSequence animal(int which) {
        return drawing(ANIMALS[which]);
    }

    /** Neither text nor a team: the handle of the sheet, and a token of an unknown team. */
    int grey() {
        return Color.parseColor(dark ? "#6A6A6A" : "#607D8B");
    }

    Drawable picture(int animal) {
        return context.getDrawable(ANIMALS[animal]).mutate();
    }

    CharSequence drawing(int id) {
        SpannableString text = new SpannableString("\uFFFC");
        text.setSpan(new Animal(context.getDrawable(id).mutate(), dark), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    /** Our font only has a zero with a slash. This shows a zero without one; the text itself stays the same. */
    private static final class PlainZeros implements TransformationMethod {
        @Override
        public CharSequence getTransformation(CharSequence source, View view) {
            if (TextUtils.indexOf(source, '0') < 0) {
                return source;
            }
            SpannableString text = new SpannableString(source);
            for (int i = TextUtils.indexOf(text, '0'); i >= 0; i = TextUtils.indexOf(text, '0', i + 1)) {
                text.setSpan(new PlainZero(), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            return text;
        }

        @Override
        public void onFocusChanged(View view, CharSequence source, boolean focused, int direction, Rect previous) {
        }
    }

    /** The letter O, as wide as a digit. */
    private static final class PlainZero extends ReplacementSpan {
        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt line) {
            if (line != null) {
                if (Build.VERSION.SDK_INT >= 33) {  // as high as a line of ordinary text
                    paint.getFontMetricsInt("0", 0, 1, 0, 1, false, line);
                } else {
                    paint.getFontMetricsInt(line);
                }
            }
            return Math.round(paint.measureText("0"));
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            float scale = paint.getTextScaleX();
            paint.setTextScaleX(scale * paint.measureText("0") / paint.measureText("O"));
            canvas.drawText("O", x, y, paint);
            paint.setTextScaleX(scale);
        }
    }

    private static final class Animal extends ReplacementSpan {
        private static final float SIZE = 1.15f;  // of the size of the text
        private final Drawable drawable;
        private final boolean dark;

        Animal(Drawable drawable, boolean dark) {
            this.drawable = drawable;
            this.dark = dark;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt line) {
            if (line != null) {
                paint.getFontMetricsInt(line);  // without this, a line with only an animal has no height
            }
            return Math.round(paint.getTextSize() * SIZE);
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            int size = Math.round(paint.getTextSize() * SIZE);
            Paint.FontMetrics font = paint.getFontMetrics();
            int up = Math.round(y + (font.ascent + font.descent) / 2 - size / 2f);
            drawable.setBounds(Math.round(x), up, Math.round(x) + size, up + size);
            drawable.setTint(dark ? LARGE : paint.getColor());
            drawable.draw(canvas);
        }
    }

    private abstract static class Plain extends Drawable {
        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static final class Stripes extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int first, second, width;
        private final IntSupplier shift;

        Stripes(IntSupplier shift, int first, int second, int width) {
            this.shift = shift;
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
            for (int x = -h - Math.floorMod(shift.getAsInt(), 2 * width); x < w; x += 2 * width) {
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
