package com.drivebridge.obd;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.widget.TextView;

final class ObdUi {
    private ObdUi() {}

    static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    static GradientDrawable workspaceBackdrop(Context context) {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{context.getColor(R.color.surface), context.getColor(R.color.bg)});
    }

    static GradientDrawable glass(Context context, float radius) {
        GradientDrawable card = new GradientDrawable();
        card.setColor(context.getColor(R.color.surface));
        card.setCornerRadius(dp(context, radius));
        card.setStroke(dp(context, 1), context.getColor(R.color.outline));
        return card;
    }

    static TextView text(Context context, CharSequence value, float size, boolean bold, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(context.getColor(color));
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }
}
