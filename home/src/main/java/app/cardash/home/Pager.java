package app.cardash.home;

import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.OverScroller;

/** Pages side by side that follow the finger. */
final class Pager extends ViewGroup {
    interface Turned { void to(int page); }

    private final OverScroller scroller;
    private final int slop;
    private final Turned turned;
    private VelocityTracker speed;
    private float downX, downY, lastX;
    private boolean dragging;
    int page;

    Pager(Context c, Turned turned) {
        super(c);
        this.turned = turned;
        scroller = new OverScroller(c, new android.view.animation.DecelerateInterpolator(1.8f));
        slop = ViewConfiguration.get(c).getScaledPagingTouchSlop();
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h));
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(getMeasuredWidth(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(getMeasuredHeight(), MeasureSpec.EXACTLY));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).layout(i * (r - l), 0, (i + 1) * (r - l), b - t);
        if (changed && !dragging) scrollTo(page * (r - l), 0);
    }

    void go(int to, boolean animate) {
        to = Math.max(0, Math.min(getChildCount() - 1, to));
        boolean other = to != page;
        page = to;
        int dx = to * getWidth() - getScrollX();
        scroller.abortAnimation();
        if (animate && dx != 0) { scroller.startScroll(getScrollX(), 0, dx, 0, 280); postInvalidateOnAnimation(); } else scrollTo(to * getWidth(), 0);
        if (other) turned.to(to);
    }

    @Override public void computeScroll() {
        if (scroller.computeScrollOffset()) { scrollTo(scroller.getCurrX(), 0); postInvalidateOnAnimation(); }
    }

    @Override public boolean shouldDelayChildPressedState() { return true; }

    /** A turning knob or keyboard can reach an app on the next page: bring that page along. */
    @Override public void requestChildFocus(View child, View focused) {
        super.requestChildFocus(child, focused);
        int i = indexOfChild(child);
        if (!isInTouchMode() && i >= 0 && i != page) go(i, true);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = e.getX();
                downY = e.getY();
                dragging = !scroller.isFinished();
                if (dragging) scroller.abortAnimation();
                track(e, true);
                break;
            case MotionEvent.ACTION_MOVE:
                track(e, false);
                float dx = Math.abs(e.getX() - downX);
                if (!dragging && dx > slop && dx > Math.abs(e.getY() - downY)) { dragging = true; lastX = e.getX(); }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                break;
            default:
        }
        return dragging;
    }

    private void track(MotionEvent e, boolean fresh) {
        if (speed == null) speed = VelocityTracker.obtain(); else if (fresh) speed.clear();
        speed.addMovement(e);
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        track(e, false);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                if (!dragging && Math.abs(e.getX() - downX) > slop) { dragging = true; lastX = e.getX(); }
                if (dragging) {
                    float dx = lastX - e.getX();
                    int most = (getChildCount() - 1) * getWidth();
                    if (getScrollX() + dx < 0 || getScrollX() + dx > most) dx /= 3; // The ends give a little.
                    scrollBy(Math.round(dx), 0);
                    lastX = e.getX();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    speed.computeCurrentVelocity(1000);
                    float v = speed.getXVelocity(), at = getScrollX() / (float) Math.max(1, getWidth());
                    float flick = getWidth() * .35f;
                    go(v < -flick ? (int) Math.floor(at) + 1 : v > flick ? (int) Math.ceil(at) - 1 : Math.round(at), true);
                }
                dragging = false;
                return true;
            default:
                return true;
        }
    }
}
