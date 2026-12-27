package com.ukriu.openfreeform;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends AppCompatActivity {
    private static final String WINDOWING_MODE = "android.activity.windowingMode";
    private static final int FREEFORM = 5;
    private final int[] presets = {R.id.compact, R.id.medium, R.id.large};
    private final List<Entry> apps = new ArrayList<>();
    private final List<Entry> matches = new ArrayList<>();
    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    private final LruCache<ComponentName, Bitmap> icons = new LruCache<>(72);
    private EditText search;
    private GridView grid;
    private AlphabetBar alphabet;
    private int preset;

    private static final class Entry {
        final ComponentName component;
        final ResolveInfo info;
        final String label, search;
        final int section;

        Entry(ResolveInfo info, PackageManager pm) {
            this.info = info;
            component = new ComponentName(info.activityInfo.packageName, info.activityInfo.name);
            label = info.loadLabel(pm).toString().trim();
            search = (label + " " + component.getPackageName()).toLowerCase(Locale.ROOT);
            section = AlphabetBar.section(label);
        }
    }

    @Override protected void onCreate(Bundle state) {
        if (getPreferences(MODE_PRIVATE).getBoolean("dynamic", false)) {
            DynamicColors.applyToActivityIfAvailable(this);
        }
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        View header = findViewById(R.id.header);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (v, window) -> {
            Insets insets = window.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            v.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return window;
        });
        header.findViewById(R.id.palette).setOnClickListener(v -> chooseColors());
        MaterialButtonToggleGroup sizes = findViewById(R.id.sizes);
        preset = getPreferences(MODE_PRIVATE).getInt("size", 1);
        sizes.check(presets[preset]);
        sizes.addOnButtonCheckedListener((group, id, checked) -> {
            if (!checked) return;
            preset = id == R.id.compact ? 0 : id == R.id.large ? 2 : 1;
            getPreferences(MODE_PRIVATE).edit().putInt("size", preset).apply();
        });
        grid = findViewById(R.id.grid);
        alphabet = findViewById(R.id.alphabet);
        alphabet.bind(grid, findViewById(R.id.letter));
        grid.setEmptyView(findViewById(R.id.empty));
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, position, id) -> launch(matches.get(position)));
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView view, int scrollState) {}
            public void onScroll(AbsListView view, int first, int count, int total) {
                if (first < matches.size()) alphabet.highlight(matches.get(first).section);
            }
        });
        search = findViewById(R.id.search);
        View clear = findViewById(R.id.clear);
        clear.setOnClickListener(v -> search.setText(""));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) {
                clear.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                filter();
            }
        });
        workers.execute(this::discover);
    }

    private void chooseColors() {
        boolean dynamic = getPreferences(MODE_PRIVATE).getBoolean("dynamic", false);
        CharSequence[] choices = DynamicColors.isDynamicColorAvailable()
                ? new CharSequence[]{getText(R.string.thistle), getText(R.string.dynamic)}
                : new CharSequence[]{getText(R.string.thistle)};
        new MaterialAlertDialogBuilder(this).setTitle(R.string.theme)
                .setSingleChoiceItems(choices, dynamic ? 1 : 0, (dialog, index) -> {
                    dialog.dismiss();
                    if (dynamic == (index == 1)) return;
                    getPreferences(MODE_PRIVATE).edit().putBoolean("dynamic", index == 1).apply();
                    recreate();
                }).show();
    }

    private void discover() {
        PackageManager pm = getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<Entry> result = new ArrayList<>();
        for (ResolveInfo info : pm.queryIntentActivities(query, 0)) {
            if (info.activityInfo.exported && !getPackageName().equals(info.activityInfo.packageName)) {
                result.add(new Entry(info, pm));
            }
        }
        Collator order = Collator.getInstance();
        result.sort((a, b) -> a.section == b.section
                ? order.compare(a.label, b.label) : Integer.compare(a.section, b.section));
        runOnUiThread(() -> {
            if (isDestroyed() || isFinishing()) return;
            apps.addAll(result);
            ((TextView) findViewById(R.id.empty)).setText(R.string.empty);
            filter();
        });
    }

    private void filter() {
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        matches.clear();
        alphabet.reset();
        for (Entry app : apps) {
            if (app.search.contains(query)) {
                alphabet.index(app.section, matches.size());
                matches.add(app);
            }
        }
        alphabet.setVisibility(matches.isEmpty() ? View.GONE : View.VISIBLE);
        adapter.notifyDataSetChanged();
        grid.setSelection(0);
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        public int getCount() { return matches.size(); }
        public Entry getItem(int position) { return matches.get(position); }
        public long getItemId(int position) { return position; }
        public View getView(int position, View cell, ViewGroup parent) {
            if (cell == null) cell = getLayoutInflater().inflate(R.layout.app_cell, parent, false);
            Entry app = getItem(position);
            ((TextView) cell.findViewById(R.id.app_label)).setText(app.label);
            ImageView image = cell.findViewById(R.id.app_icon);
            if (image.getTag() != app) {
                image.setTag(app);
                Bitmap cached = icons.get(app.component);
                image.setImageBitmap(cached);
                if (cached == null) workers.execute(() -> loadIcon(app, image));
            }
            return cell;
        }
    };

    private void loadIcon(Entry app, ImageView image) {
        Drawable icon = app.info.loadIcon(getPackageManager());
        int side = Math.round(54 * getResources().getDisplayMetrics().density);
        Bitmap bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        icon.setBounds(0, 0, side, side);
        icon.draw(new Canvas(bitmap));
        icons.put(app.component, bitmap);
        runOnUiThread(() -> {
            if (!isDestroyed() && image.getTag() == app) image.setImageBitmap(bitmap);
        });
    }

    @Override protected void onDestroy() {
        workers.shutdownNow();
        super.onDestroy();
    }

    private void launch(Entry app) {
        Point size = new Point();
        getWindowManager().getDefaultDisplay().getSize(size);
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
