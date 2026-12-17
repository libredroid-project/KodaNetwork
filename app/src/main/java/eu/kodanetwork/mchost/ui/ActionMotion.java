// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.graphics.Rect;
import android.view.*;
import android.view.animation.*;
import android.widget.*;
import eu.kodanetwork.mchost.App;
import eu.kodanetwork.mchost.R;

/** Observe touches at the window boundary. Never consume events or replace a control's listeners. */
@android.annotation.SuppressLint("RestrictedApi")
public final class ActionMotion extends androidx.appcompat.view.WindowCallbackWrapper {
    private final Window window;
    private final Rect bounds=new Rect();
    private final int slop;
    private float x,y;
    private View down;
    private Animation press;

    private ActionMotion(Window window) {
        super(window.getCallback());
        this.window=window;
        slop=ViewConfiguration.get(window.getContext()).getScaledTouchSlop();
    }

    public static <D extends Dialog> D track(D dialog) {
        install(dialog.getWindow());
        return dialog;
    }
    public static void install(Window window) {
        if (window==null || window.getCallback()==null || window.getCallback() instanceof ActionMotion) return;
        window.setCallback(new ActionMotion(window));
    }
    public static boolean enabled(View v) {
        return ValueAnimator.areAnimatorsEnabled() && App.getPrefs(v.getContext()).getBoolean("animations_enabled",true);
    }

    private View hit(View v,int x,int y) {
        if (v.getVisibility()!=View.VISIBLE || !v.isEnabled() || v.getAlpha()<.1f
                || !v.getGlobalVisibleRect(bounds) || !bounds.contains(x,y)) return null;
        if (v instanceof ViewGroup group) {
            for (int i=group.getChildCount()-1;i>=0;i--) {
                View result=hit(group.getChildAt(i),x,y);
                if (result!=null) return result;
            }
        }
        if (v instanceof EditText || v instanceof AbsSeekBar || v instanceof NumberPicker
                || v instanceof android.webkit.WebView || v instanceof ScrollView) return null;
        return v.isClickable() || v.hasOnClickListeners() ? v:null;
    }

    private static Animation scale(float from,float to,long ms) {
        Animation a=new ScaleAnimation(from,to,from,to,Animation.RELATIVE_TO_SELF,.5f,Animation.RELATIVE_TO_SELF,.5f);
        a.setDuration(ms);
        a.setInterpolator(to==1f?new OvershootInterpolator(1.5f):new DecelerateInterpolator());
        return a;
    }
    private float factor(View v) {
        return v instanceof ImageView?.87f:v.getWidth()>v.getHeight()*2?.976f:.94f;
    }

    private void begin(MotionEvent event) {
        finish(false);
        View decor=window.getDecorView();
        if (!enabled(decor)) return;
        x=event.getX();
        y=event.getY();
        View view=hit(decor,(int)x,(int)y);
        if (view==null || view.getHeight()>decor.getHeight()/2 || (view.getAnimation()!=null && !view.getAnimation().hasEnded())
                || view.getTag(R.id.sleek_touch_tag)!=null) return;
        down=view;
        press=scale(1f,factor(view),85);
        press.setFillAfter(true);
        view.startAnimation(press);
    }
    private void finish(boolean clicked) {
        View view=down;
        down=null;
        if (view==null || view.getAnimation()!=press) return;
        view.clearAnimation();
        if (!view.isAttachedToWindow()) return;
        if (!clicked) return;
        AnimationSet set=new AnimationSet(false);
        set.addAnimation(scale(factor(view),1f,230));
        String name="";
        if (view.getId()!=View.NO_ID && view.getId()!=0) {
            try { name=view.getResources().getResourceEntryName(view.getId()); }
            catch (android.content.res.Resources.NotFoundException ignored) {}
        }
        if (name.contains("back") || name.contains("next") || name.contains("send")) {
            int sign=name.contains("back")?-1:1;
            Animation slide=new TranslateAnimation(sign*4*view.getResources().getDisplayMetrics().density,0,0,0);
            slide.setDuration(240);
            slide.setInterpolator(new OvershootInterpolator());
            set.addAnimation(slide);
        } else if (view instanceof ImageView && (name.contains("refresh") || name.contains("sync") || name.contains("close"))) {
            Animation spin=new RotateAnimation(name.contains("close")?-45:-180,0,
                    Animation.RELATIVE_TO_SELF,.5f,Animation.RELATIVE_TO_SELF,.5f);
            spin.setDuration(320);
            spin.setInterpolator(new DecelerateInterpolator(1.7f));
            set.addAnimation(spin);
        }
        view.startAnimation(set);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        switch(event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> begin(event);
            case MotionEvent.ACTION_MOVE -> {
                if (down!=null && (Math.abs(event.getX()-x)>slop || Math.abs(event.getY()-y)>slop)) finish(false);
            }
            case MotionEvent.ACTION_UP -> finish(true);
            case MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN -> finish(false);
        }
        return super.dispatchTouchEvent(event);
    }
}
