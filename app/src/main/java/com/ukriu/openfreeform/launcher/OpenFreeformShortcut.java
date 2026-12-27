package com.ukriu.openfreeform.launcher;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.TextView;

import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.popup.SystemShortcut;
import com.android.launcher3.views.ActivityContext;

/** Loaded with Launcher3 as its parent so it extends the launcher's actual SystemShortcut. */
public final class OpenFreeformShortcut extends SystemShortcut {
    private final Drawable glyph;
    private final Runnable action;

    public OpenFreeformShortcut(int icon, int label, ActivityContext host, ItemInfo item,
                                View source, Drawable glyph, Runnable action) {
        super(icon, label, host, item, source);
        mAccessibilityActionId = View.generateViewId();
        this.glyph = glyph;
        this.action = action;
    }

    @Override public void setIconAndLabelFor(View icon, TextView label) {
        label.setText("OpenFreeForm");
        Drawable image = glyph.getConstantState() == null
                ? glyph.mutate() : glyph.getConstantState().newDrawable().mutate();
        image.setTintList(label.getTextColors());
        icon.setBackground(image);
    }

    @Override public void setIconAndContentDescriptionFor(ImageView icon) {
        Drawable image = glyph.getConstantState() == null
                ? glyph.mutate() : glyph.getConstantState().newDrawable().mutate();
        android.content.res.TypedArray colors = icon.getContext()
                .obtainStyledAttributes(new int[]{android.R.attr.textColorPrimary});
        try { image.setTintList(colors.getColorStateList(0)); }
        finally { colors.recycle(); }
        icon.setImageDrawable(image);
        icon.setContentDescription("OpenFreeForm");
    }

    @Override public AccessibilityNodeInfo.AccessibilityAction createAccessibilityAction(Context context) {
        return new AccessibilityNodeInfo.AccessibilityAction(mAccessibilityActionId, "OpenFreeForm");
    }

    @Override public void onClick(View view) {
        dismissTaskMenuView();
        action.run();
    }
}
