package app.cardash.home;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;

/** Colours, type and sizes. Pale grey and white by day, near black by night, with one deep gradient behind the music. */
final class Look {
    /** The choices for the music card: name, light end, deep end. */
    static final String[] THEME = {"Blue", "Green", "Plum", "Ember", "Graphite"};
    static final int[][] DEEP = {{0xFF2A4B8D, 0xFF101B3A}, {0xFF1F6B57, 0xFF0B2A26}, {0xFF6A3A86, 0xFF26123A}, {0xFFA4472B, 0xFF3A1212}, {0xFF43474F, 0xFF17191D}};
    static final int ROUTE = 0xFF2F7BF6, WARN = 0xFFFFB02E, OVER = 0xFFE5383B;
    static Typeface medium, bold;

    final boolean light;
    final int canvas, card, ink, soft, line, pill, pillInk;
    /** Pixels for one layout unit. */
    final float u;

    Look(Context c, boolean light, float u) {
        this.light = light;
        this.u = u;
        canvas = light ? 0xFFDFE1E6 : 0xFF08090B;
        card = light ? Color.WHITE : 0xFF1A1C20;
        ink = light ? 0xFF121316 : Color.WHITE;
        soft = light ? 0xFF686B74 : 0xFFA0A4AE;
        line = light ? 0xFFECEDF1 : 0xFF292C32;
        pill = light ? 0xFF121316 : Color.WHITE;
        pillInk = light ? Color.WHITE : 0xFF121316;
        if (medium == null) {
            medium = font(c, "outfit500.ttf");
            bold = font(c, "outfit600.ttf");
        }
    }

    private static Typeface font(Context c, String file) {
        try { return Typeface.createFromAsset(c.getAssets(), file); } catch (RuntimeException e) { return Typeface.create("sans-serif-medium", Typeface.NORMAL); }
    }

    int px(float units) { return Math.round(units * u); }

    GradientDrawable round(int colour, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(colour);
        g.setCornerRadius(radius * u);
        return g;
    }

    /** A shape that answers to touch, and to the turning knob some cars have. */
    Drawable touch(int colour, float radius) {
        int ripple = Color.alpha(colour) == 0 ? 0x40888C96 : Color.red(colour) + Color.green(colour) + Color.blue(colour) > 380 ? 0x33000000 : 0x44FFFFFF;
        return new RippleDrawable(ColorStateList.valueOf(ripple), round(colour, radius), round(Color.WHITE, radius));
    }
}
