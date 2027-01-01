package nl.pe1mew.ctfgui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.IntUnaryOperator;

import nl.pe1mew.ctfgui.engine.Message;

/**
 * Something that moves (G84 to G93). Every picture follows from the time alone, so it goes on where it was when the screen is drawn again.
 * In another theme or language the activity is new, and then only the last picture is shown.
 */
final class Motion extends View {
    /** Draws the picture of this moment, in seconds. Sizes are in dp. */
    interface Scene {
        void draw(Canvas canvas, float seconds);
    }

    /** What was just done is shown within a second (G86). */
    static final float DONE = 1;
    /** The team's colour fills the screen, before the message is there. */
    static final float JOINED = 0.9f;
    static final float LOOP = Float.MAX_VALUE;

    private final float density, width, height, end;
    private final DoubleSupplier time;
    private final BooleanSupplier seen;
    private final Scene scene;

    /** With a width of 0 it fills the view, and the scene finds the size itself. */
    Motion(Context context, float width, float height, float end, DoubleSupplier time, BooleanSupplier seen, Scene scene) {
        super(context);
        this.width = width;
        this.height = height;
        this.end = end;
        this.time = time;
        this.seen = seen;
        this.scene = scene;
        density = getResources().getDisplayMetrics().density;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);  // the text says it too
    }

    /** False if the phone is set to remove animations: then only the last picture is shown (G90). */
    static boolean allowed() {
        return !MainActivity.still && ValueAnimator.areAnimatorsEnabled();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float now = Math.max(0, (float) time.getAsDouble());
        canvas.save();
        if (width > 0) {
            canvas.translate(getWidth() / 2f, getHeight() / 2f);
            canvas.scale(density, density);
            canvas.translate(-width / 2, -height / 2);
        } else {
            canvas.scale(density, density);
        }
        scene.draw(canvas, allowed() ? Math.min(now, end) : end);  // also if animations are switched off halfway
        canvas.restore();
        if (allowed() && now < end) {
            if (seen.getAsBoolean()) {
                postInvalidateOnAnimation();
            } else {
                postInvalidateDelayed(250);
            }
        }
    }

    /** From 0 to 1 between these two moments. */
    static float part(float time, float from, float to) {
        return Math.max(0, Math.min(1, (time - from) / (to - from)));
    }

    /** Fast at first, and then slower. */
    static float out(float x) {
        return 1 - (1 - x) * (1 - x) * (1 - x);
    }

    /** From 0, a little over 1, and back to 1. */
    static float pop(float x) {
        float y = x - 1;
        return x <= 0 ? 0 : x >= 1 ? 1 : 1 + 2.2f * y * y * y + 1.2f * y * y;
    }

    /** The pieces: this phone, another phone, a card and a token (G85). */
    static final class Pieces {
        private final Look look;
        private final int line, team;
        private final IntUnaryOperator animalOf;
        private final Map<Integer, Drawable> pictures = new HashMap<>();  // a new one for each frame would cost battery
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG);

        /** The colour of the lines, the team of this phone or 0, and the animal of each team. */
        Pieces(Look look, int line, int team, IntUnaryOperator animalOf) {
            this.look = look;
            this.line = line;
            this.team = team;
            this.animalOf = animalOf;
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
        }

        private Paint fill(int color, float alpha) {
            fill.setColor(color);
            fill.setAlpha(Math.round(255 * alpha));
            return fill;
        }

        private Paint stroke(float width, float alpha) {
            stroke.setColor(line);
            stroke.setAlpha(Math.round(255 * alpha));
            stroke.setStrokeWidth(width);
            return stroke;
        }

        private void animal(Canvas canvas, int of, float x, float y, float size, int color, float alpha) {
            Drawable picture = pictures.computeIfAbsent(animalOf.applyAsInt(of), look::picture);
            picture.setTint(color);
            picture.setAlpha(Math.round(255 * alpha));
            canvas.save();
            canvas.translate(x - size / 2, y - size / 2);
            canvas.scale(size / 100, size / 100);
            picture.setBounds(0, 0, 100, 100);
            picture.draw(canvas);
            canvas.restore();
        }

        /** Filled, with the animal of the team. */
        void thisPhone(Canvas canvas, float x, float y, float alpha) {
            canvas.drawRoundRect(new RectF(x - 19, y - 34, x + 19, y + 34), 8, 8, fill(look.dark ? Look.LARGE : line, alpha));
            if (team > 0) {
                boolean clear = look.dark || line != Color.WHITE || look.textOn(team) == Color.WHITE;  // yellow on white is not
                animal(canvas, team, x, y, 26, clear ? look.team(team) : Color.parseColor("#111111"), alpha);
            }
        }

        void otherPhone(Canvas canvas, float x, float y, float alpha) {
            canvas.drawRoundRect(new RectF(x - 17, y - 32, x + 17, y + 32), 7, 7, stroke(4, alpha));
            canvas.drawRoundRect(new RectF(x - 6, y + 21, x + 6, y + 24), 1.5f, 1.5f, fill(line, alpha));
        }

        void card(Canvas canvas, float x, float y, float alpha) {
            canvas.drawRoundRect(new RectF(x - 31, y - 21, x + 31, y + 21), 7, 7, fill(look.dark ? Look.LARGE : line, alpha));
        }

        /** A disc with the colour and the animal of the team that it came from, or without them if that isn't known: '0'. */
        void token(Canvas canvas, float x, float y, char from, float size) {
            int of = from - '0';
            canvas.drawCircle(x, y, 19 * size, fill(line, 1));
            if (of > 0) {
                canvas.drawCircle(x, y, 15.5f * size, fill(look.team(of), 1));
                animal(canvas, of, x, y, 20 * size, look.textOn(of), 1);
            } else {
                canvas.drawCircle(x, y, 15.5f * size, fill(look.grey(), 1));
            }
        }

        private void waves(Canvas canvas, float x, float y, float time) {
            for (int i = 0; i < 3; i++) {
                float on = Math.max(0, (float) Math.sin(((time / 1.6 - i / 4.0) % 1) * 2 * Math.PI)), r = 32 + i * 15;
                canvas.drawArc(new RectF(x - r, y - r, x + r, y + r), 180 - 37, 74, false, stroke(5, 0.2f + 0.8f * on));
            }
        }
    }

    /**
     * What was just done, in the place of the sign of the message, 240 by 76: the tokens jump, and then the sign appears. This phone is on
     * the right.
     */
    static Scene done(Pieces pieces, Message message, View sign) {
        boolean in = message.move == Message.Move.CARD_IN || message.move == Message.Move.PHONE_IN;
        boolean card = message.move == Message.Move.CARD_IN || message.move == Message.Move.CARD_OUT;
        return (canvas, time) -> {
            float size = pop(part(time, 0.7f, DONE)), there = 1 - part(time, 0.62f, 0.76f);
            sign.setScaleX(size);
            sign.setScaleY(size);
            if (there == 0) {
                return;
            }
            if (card) {
                pieces.card(canvas, 48, 38, there);
            } else {
                pieces.otherPhone(canvas, 48, 38, there);
            }
            pieces.thisPhone(canvas, 192, 38, there);
            for (int i = 0; i < message.discs.length(); i++) {
                float way = out(part(time, 0.05f + i * 0.055f, 0.4f + i * 0.055f));
                if (way < 1) {
                    float x = in ? 48 + 144 * way : 192 - 144 * way;
                    pieces.token(canvas, x, 38 - 18 * (float) Math.sin(Math.PI * way), message.discs.charAt(i), 1);
                }
            }
        };
    }

    /** The card keeps coming to this phone. Without movement it is there. */
    static Scene sameCard(Pieces pieces, String discs) {
        return (canvas, time) -> {
            float t = time % 2, way = allowed() ? out(part(t, 0.2f, 0.9f)) * (1 - part(t, 1.6f, 2)) : 1, x = 48 + 78 * way;
            pieces.card(canvas, x, 38, 1);
            if (!discs.isEmpty()) {
                pieces.token(canvas, x, 38, discs.charAt(0), 0.85f);
            }
            pieces.thisPhone(canvas, 192, 38, 1);
        };
    }

    /** Looking for the other phone, and then connected with it, 290 by 90. The supplier says for how long, or gives less than 0 (G87). */
    static Scene phones(Pieces pieces, DoubleSupplier linked) {
        return (canvas, time) -> {
            float since = (float) linked.getAsDouble();
            float there = since < 0 ? 0 : allowed() ? part(since, 0, 0.3f) : 1;
            pieces.thisPhone(canvas, 212, 45, 1);
            if (there > 0) {
                pieces.otherPhone(canvas, 80, 45, there);
            }
            if (!allowed()) {
                return;
            }
            if (there == 0) {
                pieces.waves(canvas, 200, 45, time);
            }
            for (int i = 0; there == 1 && i < 3; i++) {
                float way = (since / 1.2f + i / 3f) % 1;
                canvas.drawCircle(188 - 88 * way, 45, 6, pieces.fill(pieces.line, (float) Math.sin(Math.PI * way)));
            }
        };
    }

    /** The team's colour fills the whole screen from the middle, and its animal grows with it. */
    static Scene joined(Pieces pieces, Motion[] view, int under) {
        return (canvas, time) -> {
            float w = view[0].getWidth() / view[0].density, h = view[0].getHeight() / view[0].density;
            canvas.drawColor(under);
            canvas.drawCircle(w / 2, h / 2, out(part(time, 0, 0.5f)) * (float) Math.hypot(w, h) / 2, pieces.fill(pieces.look.team(pieces.team), 1));
            float size = 190 * pop(part(time, 0.1f, 0.55f));
            if (size > 0) {
                pieces.animal(canvas, pieces.team, w / 2, h / 2, size, pieces.look.dark ? Look.LARGE : pieces.look.textOn(pieces.team), 1);
            }
            if (time >= JOINED) {
                view[0].post(() -> view[0].setVisibility(GONE));
            }
        };
    }

    /** A ring that runs empty from 10 to 0, 250 by 250. The time is what is left, in seconds (G92). */
    static Scene ring(int color, DoubleSupplier left) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(13);
        paint.setStrokeCap(Paint.Cap.ROUND);
        RectF place = new RectF(10, 10, 240, 240);
        return (canvas, time) -> {
            paint.setColor(color);
            paint.setAlpha(60);
            canvas.drawOval(place, paint);
            paint.setAlpha(255);
            double seconds = allowed() ? left.getAsDouble() : Math.ceil(left.getAsDouble());
            canvas.drawArc(place, -90, (float) (36 * Math.min(10, seconds)), false, paint);
        };
    }

    /** The ring bursts once at the start (G93). */
    static Scene burst(int color) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        return (canvas, time) -> {
            float way = part(time, 0, 0.5f);
            if (way < 1 && allowed()) {
                paint.setColor(color);
                paint.setAlpha(Math.round(255 * (1 - way)));
                paint.setStrokeWidth(1 + 12 * (1 - way));
                canvas.drawCircle(125, 125, 85 + 35 * out(way), paint);
            }
        };
    }
}
