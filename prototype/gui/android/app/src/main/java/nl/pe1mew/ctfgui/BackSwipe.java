package nl.pe1mew.ctfgui;

import android.app.Activity;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedDispatcher;

/**
 * On many phones a swipe from the edge means "back". From Android 14 the app hears from which edge it came, and can
 * use it for the neighbouring tab. A real back button has no edge.
 */
@android.annotation.TargetApi(34)
final class BackSwipe {
    private BackSwipe() {
    }

    static void install(Activity activity, Pager pager, java.util.function.BooleanSupplier closeSomething) {
        activity.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                new OnBackAnimationCallback() {
                    private boolean sliding;

                    @Override
                    public void onBackStarted(BackEvent event) {
                        int edge = event.getSwipeEdge();
                        int direction = edge == BackEvent.EDGE_LEFT ? -1 : edge == BackEvent.EDGE_RIGHT ? 1 : 0;
                        sliding = direction != 0 && pager.begin(direction);
                    }

                    @Override
                    public void onBackProgressed(BackEvent event) {
                        if (sliding) {
                            pager.drag(event.getProgress() * 0.5f);
                        }
                    }

                    @Override
                    public void onBackCancelled() {
                        if (sliding) {
                            pager.finish(false);
                        }
                        sliding = false;
                    }

                    @Override
                    public void onBackInvoked() {
                        if (sliding) {
                            pager.finish(true);
                        } else {
                            closeSomething.getAsBoolean();
                        }
                        sliding = false;
                    }
                });
    }
}
