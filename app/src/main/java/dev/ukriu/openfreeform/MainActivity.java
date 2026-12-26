package dev.ukriu.openfreeform;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity {
    // AOSP ActivityOptions.setLaunchWindowingMode is hidden from the public SDK.
    private static final String WINDOWING_MODE = "android.activity.windowingMode";
    private static final int FREEFORM = 5;

    private static final class Entry {
        final ComponentName component;
        final String label;
        final String search;

        Entry(ResolveInfo info, PackageManager pm) {
            component = new ComponentName(info.activityInfo.packageName, info.activityInfo.name);
            label = info.loadLabel(pm).toString();
            search = (label + " " + component.getPackageName()).toLowerCase(Locale.ROOT);
        }
    }

    private final List<Entry> apps = new ArrayList<>();
    private ArrayAdapter<Entry> adapter;
    private EditText search;
    private Spinner windowSize;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(0xff112631);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, 0);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextSize(28);
        title.setTextColor(0xff80e6cf);
        root.addView(title);
        TextView instructions = new TextView(this);
        instructions.setText(R.string.instructions);
        instructions.setPadding(0, pad / 2, 0, pad);
        root.addView(instructions);
        windowSize = new Spinner(this);
        windowSize.setContentDescription(getString(R.string.size));
        ArrayAdapter<CharSequence> sizes = ArrayAdapter.createFromResource(this,
                R.array.sizes, android.R.layout.simple_spinner_item);
        sizes.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        windowSize.setAdapter(sizes);
        windowSize.setSelection(getPreferences(MODE_PRIVATE).getInt("size", 1));
        root.addView(windowSize);
        search = new EditText(this);
        search.setHint(R.string.hint);
        search.setSingleLine();
        root.addView(search);
        ListView list = new ListView(this);
        TextView empty = new TextView(this);
        empty.setGravity(Gravity.CENTER);
        empty.setText(R.string.loading);
        root.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setEmptyView(empty);
        adapter = new ArrayAdapter<Entry>(this, android.R.layout.simple_list_item_2,
                android.R.id.text1) {
            @Override
            public View getView(int position, View recycled, ViewGroup parent) {
                View row = recycled == null
                        ? getLayoutInflater().inflate(android.R.layout.simple_list_item_2, parent, false)
                        : recycled;
                Entry app = getItem(position);
                TextView label = row.findViewById(android.R.id.text1);
                TextView pkg = row.findViewById(android.R.id.text2);
                label.setSingleLine();
                label.setText(app.label);
                pkg.setText(app.component.getPackageName());
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, row, position, id) -> launch(adapter.getItem(position)));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) { filter(); }
        });
        setContentView(root);
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<Entry> result = new ArrayList<>();
            for (ResolveInfo info : pm.queryIntentActivities(query, 0)) {
                if (info.activityInfo.exported && !getPackageName().equals(info.activityInfo.packageName)) {
                    result.add(new Entry(info, pm));
                }
            }
            Collator order = Collator.getInstance();
            result.sort((a, b) -> order.compare(a.label, b.label));
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                apps.addAll(result);
                empty.setText(R.string.empty);
                filter();
            });
        }, "App discovery").start();
    }

    private void filter() {
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        adapter.setNotifyOnChange(false);
        adapter.clear();
        for (Entry app : apps) {
            if (app.search.contains(query)) adapter.add(app);
        }
        adapter.notifyDataSetChanged();
    }

    private void launch(Entry app) {
        Point size = new Point();
        getWindowManager().getDefaultDisplay().getSize(size);
        int preset = windowSize.getSelectedItemPosition();
        getPreferences(MODE_PRIVATE).edit().putInt("size", preset).apply();
        int x = size.x / (preset == 0 ? 5 : preset == 2 ? 16 : 8);
        int y = size.y / (preset == 0 ? 4 : preset == 2 ? 10 : 6);
        Rect bounds = new Rect(x, y, size.x - x, size.y - y);
        Bundle options = ActivityOptions.makeBasic().setLaunchBounds(bounds).toBundle();
        options.putInt(WINDOWING_MODE, FREEFORM);
        try {
            startActivity(Intent.makeMainActivity(app.component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options);
        } catch (android.content.ActivityNotFoundException | SecurityException failure) {
            Toast.makeText(this, getString(R.string.failed, app.label), Toast.LENGTH_LONG).show();
        }
    }
}
