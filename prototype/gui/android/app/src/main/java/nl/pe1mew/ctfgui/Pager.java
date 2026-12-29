package nl.pe1mew.ctfgui;

import android.content.Context;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

import java.util.Arrays;

/** Shows one screen, and slides to the neighbour if a swipe starts at the edge (G26 and G27). */
final class Pager extends FrameLayout {
    interface Host {
        /** The neighbouring screen, or null if there is none or changing is locked. */
        View neighbour(int offset);

        void changed(int offset);
    }

    private final Host host;
    private final int slop, zone, exclusion;
    private View page, next;
    private int candidate, offset;
    private float startX, startY;

    Pager(Context context, Host host, float density) {
        super(context);
        this.host = host;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        zone = Math.round(32 * density);
        exclusion = Math.round(200 * density);  // more than this, Android doesn't allow
    }

    boolean sliding() {
        return next != null;
    }

    void show(View view) {
        removeAllViews();
        next = null;
        page = view;
        addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (changed && android.os.Build.VERSION.SDK_INT >= 29) {
            int middle = getHeight() / 2, half = Math.min(exclusion, getHeight()) / 2;
            setSystemGestureExclusionRects(Arrays.asList(new Rect(0, middle - half, zone, middle + half),
                    new Rect(getWidth() - zone, middle - half, getWidth(), middle + half)));
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startX = event.getX();
                startY = event.getY();
                candidate = startX < zone ? -1 : startX > getWidth() - zone ? 1 : 0;
                return false;
            case MotionEvent.ACTION_MOVE:
                return tryBegin(event);
            default:
                return false;
        }
    }

    private boolean tryBegin(MotionEvent event) {
        float inward = (event.getX() - startX) * -candidate;
        if (candidate != 0 && next == null && inward > slop && inward > Math.abs(event.getY() - startY)) {
            if (!begin(candidate)) {
                candidate = 0;
            }
        }
        return next != null;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                return candidate != 0;
            case MotionEvent.ACTION_MOVE:
                if (tryBegin(event)) {
                    drag((event.getX() - startX) * -candidate / getWidth());
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (next != null) {
                    finish((event.getX() - startX) * -candidate / getWidth() > 1 / 3f);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (next != null) {
                    finish(false);
                }
                return true;
            default:
                return true;
        }
    }

    /** Also used for Android's own back gesture, which starts at the same edges. */
    boolean begin(int direction) {
        if (next != null) {
            return false;
        }
        View view = host.neighbour(direction);
        if (view == null) {
            return false;
        }
        offset = direction;
        next = view;
        addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        drag(0);
        return true;
    }

    void drag(float part) {
        if (next != null) {
            float x = Math.max(0, Math.min(1, part)) * getWidth();
            page.setTranslationX(-offset * x);
            next.setTranslationX(offset * (getWidth() - x));
        }
    }

    void finish(boolean change) {
        if (next == null) {
            return;
        }
        View arriving = next;
        int direction = offset;
        page.animate().translationX(change ? -direction * getWidth() : 0).setDuration(160).start();
        arriving.animate().translationX(change ? 0 : direction * getWidth()).setDuration(160).withEndAction(() -> {
            if (next != arriving) {
                return;
            }
            next = null;
            if (change) {
                host.changed(direction);
            } else {
                removeView(arriving);
                host.changed(0);
            }
        }).start();
    }
}
