package nl.pe1mew.ctfgui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

import java.util.Random;

/** Looks like a QR code, but holds nothing. */
final class PretendCode extends View {
    private static final int SIZE = 33;
    private final Paint paint = new Paint();
    private long seed;

    PretendCode(Context context) {
        super(context);
        paint.setColor(Color.BLACK);
    }

    void show(long newSeed) {
        if (newSeed != seed) {
            seed = newSeed;
            invalidate();
        }
    }

    private static boolean corner(int x, int y, int left, int top) {
        int dx = x - left, dy = y - top;
        return dx >= 0 && dy >= 0 && dx < 7 && dy < 7 && (dx == 0 || dy == 0 || dx == 6 || dy == 6 || (dx > 1 && dx < 5 && dy > 1 && dy < 5));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Random random = new Random(seed);
        float cell = getWidth() / (float) SIZE;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                boolean dark = random.nextBoolean();
                if ((x < 8 && y < 8) || (x > SIZE - 9 && y < 8) || (x < 8 && y > SIZE - 9)) {
                    dark = corner(x, y, 0, 0) || corner(x, y, SIZE - 7, 0) || corner(x, y, 0, SIZE - 7);
                }
                if (dark) {
                    canvas.drawRect(x * cell, y * cell, (x + 1) * cell + 0.5f, (y + 1) * cell + 0.5f, paint);
                }
            }
        }
    }
}
