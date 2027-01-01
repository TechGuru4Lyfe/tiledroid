package io.github.techguru4lyfe.tiledroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

public final class MainActivity extends Activity {
    private static final int BG = 0xff0b0c0e, QUIET = 0xff24272c, INK = 0xffffffff, DIM = 0xffaab0b8, PICK = 1;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private enum Page { START, SETTINGS, BUSY, PHONE }

    private FrameLayout root;
    private Config config;
    private Disk disk;
    private Engine engine;
    private ScreenView screen;
    private LinearLayout phone, keys;
    private FrameLayout stageView;
    private TextView details;
    private Progress progress;
    private long tickAt;
    private boolean resumed;
    private Page page;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        config = new Config(this);
        disk = new Disk(this);
        getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, in) -> { pad(in); return in; });
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        showStart();
    }

    @SuppressWarnings("deprecation") private void pad(WindowInsets in) {
        if (Build.VERSION.SDK_INT >= 30) {
            Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            root.setPadding(i.left, i.top, i.right, i.bottom);
        } else root.setPadding(0, in.getSystemWindowInsetTop(), 0, in.getSystemWindowInsetBottom());
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @SuppressWarnings("deprecation") @Override public void onBackPressed() { back(); }

    private void back() {
        if (page == Page.PHONE) { Engine e = engine; if (e != null) { e.button(Engine.ESC, true); root.postDelayed(() -> e.button(Engine.ESC, false), 80); } }
        else if (page == Page.SETTINGS) showStart();
        else if (page == Page.START) finish();
    }

    private TextView text(CharSequence s, float size, int colour) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(colour);
        return t;
    }

    private TextView title(CharSequence s) {
        TextView t = text(s, 42, INK);
        t.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        t.setPadding(dp(4), dp(20), 0, dp(20));
        return t;
    }

    private StateListDrawable flat(int normal, int pressed) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, new ColorDrawable(pressed));
        s.addState(new int[]{android.R.attr.state_focused}, new ColorDrawable(pressed));
        s.addState(new int[]{}, new ColorDrawable(normal));
        return s;
    }

    private AlertDialog.Builder dialog() { return new AlertDialog.Builder(this); }

    private void message(int title, CharSequence s) {
        if (isDestroyed()) return;
        AlertDialog.Builder b = dialog().setMessage(s).setPositiveButton(android.R.string.ok, null);
        if (title != 0) b.setTitle(title);
        b.show();
    }

    private void page(Page p, View v) {
        page = p;
        phone = null;
        details = null;
        root.removeCallbacks(tick);
        root.setBackgroundColor(BG);
        root.removeAllViews();
        root.addView(v);
    }

    /* ---- start: a wall of tiles ---- */
    private void showStart() {
        bars(true);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int accent = config.accent();
        boolean ready = disk.ready(), saved = ready && disk.hasSaved(config);
        Bitmap last = saved ? BitmapFactory.decodeFile(disk.picture.getPath()) : null;

        if (last != null) {                     // the wide tile shows the middle of the last screen
            int h = Math.min(last.getHeight(), last.getWidth() / 2);
            last = Bitmap.createBitmap(last, 0, (last.getHeight() - h) / 2, last.getWidth(), h);
        }
        Tile phone = new Tile(this, ready ? accent : QUIET, R.drawable.i_phone, getString(R.string.t_phone),
                getString(!ready ? R.string.s_nodisk : saved ? R.string.s_saved : R.string.s_ready), last);
        phone.setOnClickListener(v -> { if (disk.ready()) boot(); else askDisk(); });
        Tile add = new Tile(this, ready ? QUIET : accent, R.drawable.i_disk, getString(R.string.t_disk),
                ready ? getString(R.string.s_mb, disk.base.length() >> 20) : getString(R.string.s_disk_none), null);
        add.setOnClickListener(v -> askDisk());
        Tile settings = new Tile(this, dark(accent), R.drawable.i_tune, getString(R.string.t_settings), getString(R.string.s_hw, config.ram, config.cores), null);
        settings.setOnClickListener(v -> showSettings());
        Tile reset = new Tile(this, QUIET, R.drawable.i_reset, getString(R.string.t_reset), null, null);
        reset.setOnClickListener(v -> askReset());
        Tile about = new Tile(this, QUIET, R.drawable.i_info, getString(R.string.t_about), null, null);
        about.setOnClickListener(v -> message(R.string.t_about, getString(R.string.about)));
        Tile colour = new Tile(this, accent, R.drawable.i_colour, getString(R.string.t_colour), null, null);
        colour.setOnClickListener(v -> { config.colour++; config.save(); showStart(); });

        TileWall wall = new TileWall(this, dp(5));
        // column, row, width, height on a six-column wall
        wall.put(phone, 0, 0, 6, 3);
        wall.put(add, 0, 3, 3, 3);
        wall.put(reset, 3, 3, 3, 1.5f);
        wall.put(about, 3, 4.5f, 3, 1.5f);
        wall.put(colour, 0, 6, 2, 2);
        wall.put(settings, 2, 6, 4, 2);

        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(14), dp(8), dp(14), dp(20));
        l.addView(title(getString(R.string.app_name)));
        l.addView(wall, new LinearLayout.LayoutParams(MATCH, WRAP));
        ScrollView sv = new ScrollView(this);
        sv.addView(l);
        boolean first = page == null || page == Page.PHONE || page == Page.BUSY;
        page(Page.START, sv);
        if (first) for (int i = 0; i < wall.getChildCount(); i++) {
            View v = wall.getChildAt(i);
            v.setTranslationY(dp(50));
            v.setAlpha(0);
            v.animate().translationY(0).alpha(1).setStartDelay(35L * i).setDuration(220).start();
        }
    }

    private static int dark(int c) { return Color.rgb(Color.red(c) * 7 / 10, Color.green(c) * 7 / 10, Color.blue(c) * 7 / 10); }

    private void askReset() {
        if (!disk.overlay.exists()) return;
        dialog().setTitle(R.string.t_reset).setMessage(R.string.reset_ask).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.t_reset, (d, i) -> { disk.reset(); showStart(); }).show();
    }

    /* ---- adding the disk ---- */
    private void askDisk() {
        dialog().setTitle(R.string.t_disk).setMessage(R.string.disk_ask).setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.pick, (d, i) ->
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK)).show();
    }

    @SuppressWarnings("deprecation") @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null || data.getData() == null || page == Page.PHONE || page == Page.BUSY) return;
        Uri u = data.getData();
        long size = -1;
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) size = c.getLong(0);
        } catch (RuntimeException ignored) { }
        long need = Math.max(size, 1L << 30) + (3L << 30);      // room for the changes and a saved phone as well
        if (getFilesDir().getUsableSpace() < need) { message(0, getString(R.string.no_space, (need >> 30) + 1)); return; }
        TextView s = busy(R.string.t_disk);
        long total = size;
        new Thread(() -> {
            String error = null;
            try (InputStream in = getContentResolver().openInputStream(u)) {
                if (in == null) throw new IOException("no file");
                long[] last = {-1};
                disk.add(in, n -> {
                    long mb = n >> 20;
                    if (mb / 8 == last[0]) return;
                    last[0] = mb / 8;
                    // a zip grows while it is unpacked, so a percentage would pass 100
                    runOnUiThread(() -> s.setText(total > 0 && n <= total ? getString(R.string.copying, (int) (n * 100 / total)) : getString(R.string.copying_mb, mb)));
                });
            } catch (Disk.BadDisk e) { error = getString(e.text); }
            catch (Exception e) { error = String.valueOf(e.getMessage()); }
            String why = error;
            runOnUiThread(() -> { if (isDestroyed()) return; showStart(); if (why != null) message(0, why); });
        }, "copy").start();
    }

    private TextView busy(int name) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(18), 0, dp(18), 0);
        l.addView(title(getString(name)));
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(config.accent()));
        l.addView(bar, new LinearLayout.LayoutParams(MATCH, dp(20)));
        TextView s = text("", 15, DIM);
        s.setPadding(dp(4), dp(12), 0, 0);
        l.addView(s);
        page(Page.BUSY, l);
        return s;
    }

    /* ---- settings ---- */
    private void showSettings() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(18), dp(8), dp(18), dp(24));
        l.addView(title(getString(R.string.t_settings)));
        String[] ram = new String[Config.RAM.length], cores = new String[Config.CORES.length];
        int r = 0, c = 0;
        for (int i = 0; i < ram.length; i++) { ram[i] = String.valueOf(Config.RAM[i]); if (Config.RAM[i] == config.ram) r = i; }
        for (int i = 0; i < cores.length; i++) { cores[i] = String.valueOf(Config.CORES[i]); if (Config.CORES[i] == config.cores) c = i; }
        choice(l, R.string.set_ram, ram, r, false, i -> config.ram = Config.RAM[i]);
        choice(l, R.string.set_cores, cores, c, false, i -> config.cores = Config.CORES[i]);
        choice(l, R.string.set_screen, new String[]{getString(R.string.v_land), getString(R.string.v_port)}, config.portrait ? 1 : 0, true, i -> config.portrait = i == 1);
        choice(l, R.string.set_touch, new String[]{getString(R.string.v_direct), getString(R.string.v_pad)}, config.pad ? 1 : 0, true, i -> config.pad = i == 1);
        TextView n = text(getString(R.string.set_note), 14, DIM);
        n.setPadding(dp(4), dp(24), 0, 0);
        l.addView(n);
        ScrollView sv = new ScrollView(this);
        sv.addView(l);
        page(Page.SETTINGS, sv);
    }

    private interface Pick { void at(int i); }

    private void choice(LinearLayout l, int name, String[] values, int now, boolean stacked, Pick p) {
        TextView t = text(getString(name), 16, INK);
        t.setPadding(dp(4), dp(18), 0, dp(8));
        l.addView(t);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        for (int i = 0; i < values.length; i++) {
            int k = i;
            TextView b = text(values[i], 15, INK);
            b.setGravity(stacked ? Gravity.CENTER_VERTICAL : Gravity.CENTER);
            b.setPadding(dp(14), 0, dp(14), 0);
            b.setSelected(i == now);
            b.setBackground(flat(i == now ? config.accent() : QUIET, dark(config.accent())));
            b.setOnClickListener(v -> { p.at(k); config.save(); showSettings(); });
            LinearLayout.LayoutParams lp = stacked ? new LinearLayout.LayoutParams(MATCH, dp(48)) : new LinearLayout.LayoutParams(0, dp(48), 1);
            lp.setMargins(0, 0, stacked || i == values.length - 1 ? 0 : dp(5), stacked ? dp(5) : 0);
            row.addView(b, lp);
        }
        l.addView(row);
    }

    /* ---- the running phone ---- */
    private void boot() {
        busy(R.string.starting);
        Engine e = new Engine(this, new Config(this), disk);
        engine = e;
        new Thread(() -> {
            try {
                e.start(this);
                Progress p = new Progress(words(), getResources().getConfiguration().getLocales().get(0).getLanguage().equals("tr"));
                if (e.resumed && disk.progress.exists()) p.restore(new String(java.nio.file.Files.readAllBytes(disk.progress.toPath()), java.nio.charset.StandardCharsets.UTF_8));
                progress = p;
                Thread names = new Thread(() -> {
                    try { p.setMap(DiskMap.build(disk.base)); }
                    catch (IOException | RuntimeException | OutOfMemoryError ignored) { }      // then files stay without names
                }, "names");
                names.setPriority(Thread.MIN_PRIORITY);
                names.start();
                runOnUiThread(() -> { if (engine == e) showPhone(e); });
            } catch (Exception x) { runOnUiThread(() -> { if (engine == e) fail(String.valueOf(x.getMessage())); }); }
        }, "boot").start();
    }

    private void fail(String why) {
        leave();
        message(R.string.failed, why);
    }

    private void showPhone(Engine e) {
        screen = new ScreenView(this, e);
        LinearLayout l = new LinearLayout(this);
        stageView = new FrameLayout(this);
        stageView.addView(screen);
        TextView d = text("", 11, INK);
        d.setTypeface(Typeface.MONOSPACE);
        d.setBackgroundColor(0xb0000000);
        d.setPadding(dp(10), dp(8), dp(10), dp(8));
        d.setTextIsSelectable(false);
        l.addView(stageView);
        keys = new LinearLayout(this);
        keys.setBackgroundColor(Color.BLACK);
        key(R.drawable.i_back, R.string.k_back, Engine.ESC);
        key(R.drawable.i_home, R.string.k_start, Engine.F2);
        key(R.drawable.i_find, R.string.k_search, Engine.F3);
        key(R.drawable.i_power, R.string.k_power, Engine.F12);
        ImageView more = icon(R.drawable.i_more, R.string.k_close);
        more.setOnClickListener(v -> askClose());
        l.addView(keys);
        page(Page.PHONE, l);
        phone = l;
        details = d;
        stageView.addView(d, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM));
        arrange();
        tickAt = 0;
        tick.run();
        root.setBackgroundColor(Color.BLACK);
        bars(false);
        screen.onDead = () -> fail(e.log());
        screen.setRunning(resumed);
        e.pause(!resumed);
    }

    /** Buttons go below an upright screen and beside a wide one. */
    private void arrange() {
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        phone.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        stageView.setLayoutParams(wide ? new LinearLayout.LayoutParams(0, MATCH, 1) : new LinearLayout.LayoutParams(MATCH, 0, 1));
        keys.setOrientation(wide ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        keys.setLayoutParams(wide ? new LinearLayout.LayoutParams(dp(56), MATCH) : new LinearLayout.LayoutParams(MATCH, dp(56)));
        for (int i = 0; i < keys.getChildCount(); i++)
            keys.getChildAt(i).setLayoutParams(wide ? new LinearLayout.LayoutParams(MATCH, 0, 1) : new LinearLayout.LayoutParams(0, MATCH, 1));
    }

    private String[] words() {
        String[] w = getResources().getStringArray(R.array.progress);
        return w.length == Progress.WORDS ? w : java.util.Arrays.copyOf(w, Progress.WORDS);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Engine e = engine;
            if (e == null || details == null || page != Page.PHONE) return;
            long t = android.os.SystemClock.elapsedRealtime();
            if (tickAt != 0 && resumed) progress.pass(t - tickAt);
            tickAt = t;
            String n = e.news();
            if (n != null) progress.report(n);
            showDetails();
            root.postDelayed(this, 250);
        }
    };

    /** The first line, the verdict, stands out. */
    private CharSequence coloured(String s) {
        android.text.SpannableString t = new android.text.SpannableString(s);
        int n = Math.max(0, s.indexOf('\n'));
        t.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, n, 0);
        t.setSpan(new android.text.style.RelativeSizeSpan(1.3f), 0, n, 0);
        return t;
    }

    /** Under the picture where there is room for it, otherwise over its lower part. Touches go through. */
    private void showDetails() {
        details.setVisibility(config.details ? View.VISIBLE : View.GONE);
        screen.setTop(config.details && stageView.getHeight() > stageView.getWidth());
        if (!config.details) return;
        int room = screen.below(), line = Math.max(1, details.getLineHeight()), head = 14 * line + dp(16);
        boolean under = room > head + 2 * line;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) details.getLayoutParams();
        int h = under ? room : WRAP, w = under ? MATCH : Math.min(dp(340), stageView.getWidth());
        if (lp.height != h || lp.width != w) { lp.height = h; lp.width = w; lp.gravity = Gravity.BOTTOM | Gravity.START; details.setLayoutParams(lp); }
        // long lines wrap, so leave some spare room
        details.setText(coloured(progress.panel(under ? Math.max(1, (room - head) / line - 3) : 2)));
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (phone != null) arrange();
        else if (page == Page.START) showStart();
        else if (page == Page.SETTINGS) showSettings();
    }

    private ImageView icon(int image, int name) {
        ImageView i = new ImageView(this);
        i.setImageResource(image);
        i.setScaleType(ImageView.ScaleType.CENTER);
        i.setContentDescription(getString(name));
        i.setBackground(flat(Color.BLACK, dark(config.accent())));
        keys.addView(i);
        return i;
    }

    /** Held as long as the finger stays, because the phone treats long presses differently. */
    private void key(int image, int name, int code) {
        icon(image, name).setOnTouchListener((v, ev) -> {
            Engine e = engine;
            if (e == null) return false;
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { v.setPressed(true); e.button(code, true); }
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { v.setPressed(false); e.button(code, false); }
            return true;
        });
    }

    private void askClose() {
        String[] items = {getString(R.string.close_save), getString(R.string.close_off), getString(config.details ? R.string.details_hide : R.string.details_show), getString(R.string.details_copy)};
        dialog().setItems(items, (d, i) -> {
            if (engine == null || page != Page.PHONE) return;
            if (i == 0) save();
            else if (i == 1) askOff();
            else if (i == 2) { config.details = !config.details; config.save(); showDetails(); }
            else getSystemService(android.content.ClipboardManager.class).setPrimaryClip(android.content.ClipData.newPlainText("tiledroid", version() + progress.all() + disk.hotText()));
        }).show();
    }

    private String version() {
        try { return "tiledroid " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName + "\n"; }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { return ""; }
    }

    private void askOff() {
        dialog().setMessage(R.string.off_ask).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.close_off, (d, i) -> { if (engine != null) { disk.picture.delete(); leave(); } }).show();
    }

    private void save() {
        Engine e = engine;
        if (e == null) return;
        Bitmap shot = screen == null ? null : screen.picture();
        if (screen != null) screen.setRunning(false);
        screen = null;
        busy(R.string.saving);
        bars(true);
        new Thread(() -> {
            String error = null;
            try {
                java.nio.file.Files.write(disk.progress.toPath(), progress.store().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                e.save();
                if (shot != null) try (FileOutputStream o = new FileOutputStream(disk.picture)) { shot.compress(Bitmap.CompressFormat.PNG, 100, o); }
            } catch (Exception x) { error = String.valueOf(x.getMessage()); }
            String why = error;
            runOnUiThread(() -> {
                if (engine != e) return;
                if (why == null || !e.alive()) leave(); else { showPhone(e); }
                if (why != null) message(R.string.save_failed, why);
            });
        }, "save").start();
    }

    private void leave() {
        if (screen != null) screen.setRunning(false);
        screen = null;
        Engine e = engine;
        engine = null;
        if (e == null) { showStart(); return; }
        busy(R.string.k_close);
        bars(true);
        e.stop();
        new Thread(() -> {
            try { e.awaitEnd(); } catch (InterruptedException ignored) { }
            runOnUiThread(() -> { if (!isDestroyed() && page == Page.BUSY) showStart(); });
        }, "end").start();
    }

    @SuppressWarnings("deprecation") private void bars(boolean visible) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if (visible) c.show(WindowInsets.Type.systemBars()); else c.hide(WindowInsets.Type.systemBars());
        } else getWindow().getDecorView().setSystemUiVisibility(visible ? 0 : View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
    }

    @Override protected void onResume() { super.onResume(); resumed = true; if (engine != null && page == Page.PHONE) engine.pause(false); if (screen != null) screen.setRunning(true); }
    @Override protected void onPause() { super.onPause(); resumed = false; if (screen != null) screen.setRunning(false); if (engine != null && page == Page.PHONE) engine.pause(true); }
    @Override protected void onDestroy() { super.onDestroy(); if (engine != null) engine.stop(); engine = null; }
}
