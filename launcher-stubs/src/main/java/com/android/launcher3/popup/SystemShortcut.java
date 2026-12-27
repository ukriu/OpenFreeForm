package com.android.launcher3.popup;

import android.content.Context;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.TextView;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.views.ActivityContext;

// Signatures only. This library must remain compileOnly.
public abstract class SystemShortcut extends ItemInfo implements View.OnClickListener {
    protected int mAccessibilityActionId;
    public SystemShortcut(int icon, int label, ActivityContext target, ItemInfo item, View source) {}
    public void setIconAndLabelFor(View icon, TextView label) {}
    public void setIconAndContentDescriptionFor(ImageView icon) {}
    public AccessibilityNodeInfo.AccessibilityAction createAccessibilityAction(Context context) { return null; }
    public void dismissTaskMenuView() {}
}
