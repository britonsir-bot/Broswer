package com.aurexis.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import android.text.TextUtils;
import org.mozilla.geckoview.*;
import org.json.JSONArray;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * AUREXIS Browser 2 — lightweight GeckoView browser shell.
 * UI is deliberately built with platform widgets to avoid a heavy UI toolkit.
 */
public class MainActivity extends Activity {
    private static final String HOME = "https://duckduckgo.com/";
    private static final String PREFS = "aurexis_browser";
    private static final String KEY_THEME = "theme";
    private static final String KEY_TABS = "tabs";
    private static final String KEY_ACTIVE = "active";
    private static final int MAX_TABS = 8;
    private static final int THEME_SYSTEM = 0, THEME_LIGHT = 1, THEME_DARK = 2;

    private int themeMode = THEME_SYSTEM;
    private int bg, surface, surface2, textColor, muted, accent, outline;
    private GeckoRuntime runtime;
    private WebExtensionController extensions;
    private LinearLayout root, tabStrip;
    private EditText address;
    private FrameLayout content;
    private TextView pageStatus, tabCountView;
    private final ArrayList<Tab> tabs = new ArrayList<>();
    private final ArrayList<String> history = new ArrayList<>();
    private int active = 0;
    private static final int REQUEST_VAULT_UNLOCK = 7401;

    private static final class Tab {
        GeckoSession session;
        GeckoView view;
        String title = "New tab";
        String uri = HOME;
        boolean canGoBack = false;
        boolean canGoForward = false;
        boolean isPrivate = false;
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + .5f);
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private boolean dark() {
        if (themeMode == THEME_DARK) return true;
        if (themeMode == THEME_LIGHT) return false;
        int night = getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return night == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private void resolveColors() {
        boolean d = dark();
        bg = d ? 0xFF101923 : 0xFFF2F6FB;
        surface = d ? 0xFF1B2936 : 0xFFFFFFFF;
        surface2 = d ? 0xFF223545 : 0xFFE8F0F6;
        textColor = d ? 0xFFE8EDF2 : 0xFF18212A;
        muted = d ? 0xFF9BA8B5 : 0xFF667482;
        accent = d ? 0xFF42C7B8 : 0xFF087F83;
        outline = d ? 0xFF344A5B : 0xFFD7E1E9;
    }

    private GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private TextView label(String value, int size, int color) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        return v;
    }

    private TextView action(String glyph, String description, Runnable callback) {
        TextView v = label(glyph, 21, textColor);
        v.setContentDescription(description);
        v.setBackground(shape(surface2, 13, 0));
        v.setOnClickListener(view -> callback.run());
        return v;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        themeMode = prefs().getInt(KEY_THEME, THEME_SYSTEM);
        resolveColors();
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        applySystemBarContrast();
        ContentBlocking.Settings blocking = new ContentBlocking.Settings.Builder()
                .antiTracking(ContentBlocking.AntiTracking.STRICT)
                .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_NON_TRACKERS)
                .cookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.STRICT)
                .strictSocialTrackingProtection(true)
                .cookiePurging(true)
                .bounceTrackingProtectionMode(
                        ContentBlocking.BounceTrackingProtectionMode.BOUNCE_TRACKING_PROTECTION_MODE_ENABLED)
                .emailTrackerBlockingPrivateMode(true)
                .build();
        GeckoRuntimeSettings runtimeSettings = new GeckoRuntimeSettings.Builder()
                .contentBlocking(blocking)
                .globalPrivacyControlEnabled(true)
                .build();
        runtime = GeckoRuntime.create(this, runtimeSettings);
        runtime.getSettings().setFingerprintingProtection(true);
        runtime.getSettings().setFingerprintingProtectionPrivateBrowsing(true);
        extensions = runtime.getWebExtensionController();
        extensions.setPromptDelegate(new WebExtensionController.PromptDelegate() {
            @Override public GeckoResult<WebExtension.PermissionPromptResponse> onInstallPromptRequest(
                    WebExtension extension, String[] permissions, String[] origins, String[] dataPermissions) {
                GeckoResult<WebExtension.PermissionPromptResponse> result = new GeckoResult<>();
                String details = "Extension: " + extension.metaData.name + "\nVersion: " + extension.metaData.version
                        + "\n\nPermissions:\n" + joinPermissions(permissions, origins, dataPermissions)
                        + "\n\nOnly install extensions you trust.";
                runOnUiThread(() -> new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Review extension permissions").setMessage(details)
                        .setPositiveButton("Install", (d, w) -> result.complete(
                                new WebExtension.PermissionPromptResponse(true, false, false)))
                        .setNegativeButton("Cancel", (d, w) -> result.complete(
                                new WebExtension.PermissionPromptResponse(false, false, false)))
                        .setOnCancelListener(d -> result.complete(
                                new WebExtension.PermissionPromptResponse(false, false, false))).show());
                return result;
            }
            @Override public GeckoResult<GeckoResult.AllowOrDeny> onOptionalPrompt(
                    WebExtension extension, String[] permissions, String[] origins, String[] dataPermissions) {
                GeckoResult<GeckoResult.AllowOrDeny> result = new GeckoResult<>();
                String details = joinPermissions(permissions, origins, dataPermissions);
                runOnUiThread(() -> new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Extension requests permissions").setMessage(details)
                        .setPositiveButton("Allow", (d, w) -> result.complete(GeckoResult.AllowOrDeny.ALLOW))
                        .setNegativeButton("Deny", (d, w) -> result.complete(GeckoResult.AllowOrDeny.DENY))
                        .setOnCancelListener(d -> result.complete(GeckoResult.AllowOrDeny.DENY)).show());
                return result;
            }
        });
        restoreTabs();
        buildUI();
        if (tabs.isEmpty()) addTab(HOME);
        else showActiveTab();
        handleIncoming(getIntent());
    }

    private void applySystemBarContrast() {
        int flags = dark() ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncoming(intent);
    }

    private void handleIncoming(android.content.Intent intent) {
        if (intent == null || intent.getDataString() == null) return;
        String incoming = intent.getDataString();
        if (current() == null) addTab(incoming); else navigateTo(incoming);
    }

    private void buildUI() {
        View oldPage = current() == null ? null : current().view;
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        setContentView(root);

        // Compact browser toolbar with address, tab count and menu.
        LinearLayout addressRow = new LinearLayout(this);
        addressRow.setGravity(Gravity.CENTER_VERTICAL);
        addressRow.setPadding(dp(10), dp(7), dp(10), dp(7));
        addressRow.setBackgroundColor(bg);
        TextView mark = label("A", 15, 0xFFFFFFFF);
        mark.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        mark.setBackground(shape(accent, 11, 0));
        LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(dp(32), dp(36));
        markParams.setMargins(0, 0, dp(7), 0);
        addressRow.addView(mark, markParams);
        LinearLayout addressShell = new LinearLayout(this);
        addressShell.setGravity(Gravity.CENTER_VERTICAL);
        addressShell.setPadding(dp(11), 0, dp(7), 0);
        addressShell.setBackground(shape(surface, 20, outline));
        address = new EditText(this);
        address.setSingleLine(true);
        address.setTextSize(14);
        address.setTextColor(textColor);
        address.setHintTextColor(muted);
        address.setHint("Search or enter address");
        address.setPadding(dp(5), 0, dp(5), 0);
        address.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        address.setSelectAllOnFocus(true);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        address.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                submitAddress();
                return true;
            }
            return false;
        });
        addressShell.addView(label("⌕", 19, muted), new LinearLayout.LayoutParams(dp(25), -1));
        addressShell.addView(address, new LinearLayout.LayoutParams(0, dp(42), 1));
        addressShell.addView(action("↻", "Reload page", this::reload), new LinearLayout.LayoutParams(dp(34), dp(36)));
        addressRow.addView(addressShell, new LinearLayout.LayoutParams(0, dp(44), 1));
        tabCountView = label(Integer.toString(tabs.size()), 12, textColor);
        tabCountView.setBackground(shape(surface2, 13, outline));
        tabCountView.setOnClickListener(v -> showTabOverview());
        LinearLayout.LayoutParams tabParams = new LinearLayout.LayoutParams(dp(38), dp(38));
        tabParams.setMargins(dp(7), 0, dp(5), 0);
        addressRow.addView(tabCountView, tabParams);
        addressRow.addView(action("⋮", "Browser menu", this::showMenu), new LinearLayout.LayoutParams(dp(34), dp(38)));
        root.addView(addressRow);

        content = new FrameLayout(this);
        content.setBackgroundColor(surface);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        if (oldPage != null) {
            if (oldPage.getParent() instanceof android.view.ViewGroup)
                ((android.view.ViewGroup) oldPage.getParent()).removeView(oldPage);
            content.addView(oldPage);
        }

        LinearLayout bottom = new LinearLayout(this);
        bottom.setGravity(Gravity.CENTER);
        bottom.setPadding(dp(10), dp(8), dp(10), dp(8));
        bottom.setBackground(shape(surface, 20, outline));
        bottom.setElevation(dp(4));
        LinearLayout.LayoutParams bottomParams = new LinearLayout.LayoutParams(-1, dp(58));
        bottomParams.setMargins(dp(12), dp(7), dp(12), dp(3));
        bottom.addView(bottomAction("‹", "Back", this::goBack));
        bottom.addView(bottomAction("›", "Forward", this::goForward));
        bottom.addView(bottomAction("⌂", "Home", () -> navigateTo(HOME)));
        bottom.addView(bottomAction("＋", "New tab", () -> addTab(HOME)));
        bottom.addView(bottomAction("▢", "Tabs", this::showTabOverview));
        root.addView(bottom, bottomParams);

        pageStatus = label("Ready", 10, muted);
        pageStatus.setGravity(Gravity.CENTER_VERTICAL | Gravity.LEFT);
        pageStatus.setPadding(dp(16), dp(4), dp(16), dp(6));
        pageStatus.setBackgroundColor(surface);
        root.addView(pageStatus);
        refreshTabs();
        if (current() != null) address.setText(current().uri);
    }

    private View buildStartPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(24), dp(20), dp(20));
        page.setBackgroundColor(surface);

        TextView logo = label("AUREXIS", 27, textColor);
        logo.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView version = label("BROWSER 2", 11, accent);
        version.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView motto = label("Fast  ·  Private  ·  Yours", 12, muted);
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setPadding(0, dp(28), 0, dp(22));
        brand.setGravity(Gravity.CENTER);
        brand.addView(logo);
        brand.addView(version);
        brand.addView(motto);
        page.addView(brand);

        LinearLayout search = new LinearLayout(this);
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setPadding(dp(12), 0, dp(6), 0);
        search.setBackground(shape(surface2, 18, outline));
        EditText query = new EditText(this);
        query.setSingleLine(true);
        query.setTextSize(14);
        query.setTextColor(textColor);
        query.setHintTextColor(muted);
        query.setHint("Search or enter address");
        query.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        query.setImeOptions(EditorInfo.IME_ACTION_GO);
        query.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        query.setOnEditorActionListener((v, id, event) -> {
            if (id == EditorInfo.IME_ACTION_GO || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                navigateTo(normalizeInput(query.getText().toString().trim()));
                return true;
            }
            return false;
        });
        search.addView(label("⌕", 20, muted), new LinearLayout.LayoutParams(dp(28), dp(48)));
        search.addView(query, new LinearLayout.LayoutParams(0, dp(48), 1));
        TextView go = label("→", 20, accent);
        go.setOnClickListener(v -> navigateTo(normalizeInput(query.getText().toString().trim())));
        search.addView(go, new LinearLayout.LayoutParams(dp(38), dp(44)));
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, dp(50));
        searchParams.setMargins(0, 0, 0, dp(24));
        page.addView(search, searchParams);

        TextView shortcutsTitle = label("SHORTCUTS", 11, muted);
        shortcutsTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        shortcutsTitle.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        page.addView(shortcutsTitle);
        String[][] sites = {
            {"▶", "YouTube", "https://youtube.com"},
            {"◉", "DuckDuckGo", "https://duckduckgo.com"},
            {"W", "Wikipedia", "https://wikipedia.org"},
            {"⌘", "GitHub", "https://github.com"},
            {"●", "Reddit", "https://reddit.com"},
            {"𝕏", "X", "https://x.com"},
            {"✳", "OpenAI", "https://openai.com"},
            {"+", "Add", ""}
        };
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < sites.length; i += 4) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < i + 4; j++) {
                final String url = sites[j][2];
                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER);
                tile.setPadding(dp(3), dp(9), dp(3), dp(8));
                TextView glyph = label(sites[j][0], 22, accent);
                glyph.setBackground(shape(surface2, 15, outline));
                tile.addView(glyph, new LinearLayout.LayoutParams(dp(48), dp(48)));
                tile.addView(label(sites[j][1], 10, textColor));
                tile.setOnClickListener(v -> {
                    if (url.isEmpty()) addShortcut();
                    else navigateTo(url);
                });
                row.addView(tile, new LinearLayout.LayoutParams(0, dp(82), 1));
            }
            grid.addView(row);
        }
        page.addView(grid);

        LinearLayout recentHead = new LinearLayout(this);
        recentHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView recentTitle = label("RECENTLY VISITED", 11, muted);
        recentTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        recentTitle.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        recentHead.addView(recentTitle, new LinearLayout.LayoutParams(0, dp(40), 1));
        TextView viewAll = label("View all  ›", 11, accent);
        viewAll.setOnClickListener(v -> showHistory());
        recentHead.addView(viewAll);
        page.addView(recentHead);
        LinearLayout recent = new LinearLayout(this);
        recent.setOrientation(LinearLayout.VERTICAL);
        int shown = 0;
        for (int i = history.size() - 1; i >= 0 && shown < 4; i--) {
            final String url = history.get(i);
            TextView item = label("◉   " + shorten(url, 42), 12, textColor);
            item.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
            item.setPadding(dp(12), 0, dp(10), 0);
            item.setBackground(shape(surface2, 12, outline));
            item.setOnClickListener(v -> navigateTo(url));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, dp(42));
            rp.setMargins(0, 0, 0, dp(5));
            recent.addView(item, rp);
            shown++;
        }
        if (shown == 0) {
            TextView empty = label("Your recent pages will appear here", 12, muted);
            empty.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
            recent.addView(empty, new LinearLayout.LayoutParams(-1, dp(42)));
        }
        page.addView(recent);
        scroll.addView(page);
        return scroll;
    }

    private void addShortcut() {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setHint("https://example.com");
        new AlertDialog.Builder(this).setTitle("Open website").setView(field)
                .setPositiveButton("Open", (d, w) -> {
                    String value = field.getText().toString().trim();
                    if (!value.isEmpty()) navigateTo(normalizeInput(value));
                }).setNegativeButton("Cancel", null).show();
    }

    private View bottomAction(String glyph, String desc, Runnable run) {
        TextView item = label(glyph, 22, textColor);
        item.setContentDescription(desc);
        item.setOnClickListener(v -> run.run());
        bottomItemPadding(item);
        return item;
    }

    private void bottomItemPadding(TextView item) {
        item.setPadding(dp(17), dp(5), dp(17), dp(5));
        item.setBackground(shape(surface, 12, 0));
    }

    private Tab current() {
        return active >= 0 && active < tabs.size() ? tabs.get(active) : null;
    }

    private void createSession(Tab tab) {
        GeckoSessionSettings settings = new GeckoSessionSettings.Builder()
                .usePrivateMode(tab.isPrivate)
                .useTrackingProtection(true)
                .build();
        tab.session = new GeckoSession(settings);
        tab.session.open(runtime);
        tab.view = new GeckoView(this);
        tab.view.setSession(tab.session);
        tab.session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public void onLocationChange(GeckoSession session, String uri,
                    List<GeckoSession.PermissionDelegate.ContentPermission> perms, Boolean userGesture) {
                tab.uri = uri == null ? "" : uri;
                if (tabs.indexOf(tab) == active && address != null) address.setText(tab.uri);
                if (!tab.isPrivate && !TextUtils.isEmpty(tab.uri)
                        && (tab.uri.startsWith("http://") || tab.uri.startsWith("https://")))
                    addHistory(tab.uri);
            }
            @Override public void onCanGoBack(GeckoSession session, boolean canGoBack) {
                tab.canGoBack = canGoBack;
            }
            @Override public void onCanGoForward(GeckoSession session, boolean canGoForward) {
                tab.canGoForward = canGoForward;
            }
        });
        tab.session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override public void onPageStart(GeckoSession session, String uri) {
                if (tabs.indexOf(tab) == active && pageStatus != null) pageStatus.setText("Loading page…");
            }
            @Override public void onPageStop(GeckoSession session, boolean success) {
                if (tabs.indexOf(tab) == active && pageStatus != null)
                    pageStatus.setText(success ? "Page ready · GeckoView" : "Page load failed");
            }
        });
        tab.session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onTitleChange(GeckoSession session, String title) {
                tab.title = TextUtils.isEmpty(title) ? "Untitled" : title;
                if (tabs.indexOf(tab) == active) refreshTabs();
            }
        });
    }

    /** Defer Gecko session creation for restored background tabs. */
    private void ensureSession(Tab tab) {
        if (tab == null || tab.session != null) return;
        createSession(tab);
        if (!HOME.equals(tab.uri)) tab.session.loadUri(TextUtils.isEmpty(tab.uri) ? HOME : tab.uri);
    }

    private void addTab(String uri) {
        addTab(uri, false);
    }

    private void addPrivateTab() { addTab(HOME, true); }

    private void addTab(String uri, boolean privateMode) {
        if (HOME.equals(uri)) uri = prefs().getString("homepage", HOME);
        if (tabs.size() >= MAX_TABS) {
            Toast.makeText(this, "Close a tab before opening another (8-tab limit)", Toast.LENGTH_SHORT).show();
            return;
        }
        if (current() != null && current().session != null) current().session.setActive(false);
        Tab tab = new Tab();
        tab.uri = uri;
        tab.isPrivate = privateMode;
        createSession(tab);
        tabs.add(tab);
        active = tabs.size() - 1;
        tab.session.setActive(true);
        if (content != null) {
            content.removeAllViews();
            if (HOME.equals(uri)) content.addView(buildStartPage());
            else content.addView(tab.view);
        }
        if (address != null) address.setText(HOME.equals(uri) ? "" : uri);
        refreshTabs();
        if (!HOME.equals(uri)) tab.session.loadUri(uri);
        saveTabs();
    }

    private void selectTab(int index) {
        if (index < 0 || index >= tabs.size() || index == active) return;
        if (current() != null && current().session != null) current().session.setActive(false);
        active = index;
        ensureSession(current());
        current().session.setActive(true);
        showActiveTab();
    }

    private void showActiveTab() {
        if (current() == null || content == null) return;
        ensureSession(current());
        if (current().view.getParent() instanceof android.view.ViewGroup)
            ((android.view.ViewGroup) current().view.getParent()).removeView(current().view);
        content.removeAllViews();
        if (HOME.equals(current().uri)) {
            content.addView(buildStartPage());
            address.setText("");
        } else {
            content.addView(current().view);
            address.setText(current().uri);
        }
        refreshTabs();
        saveTabs();
    }

    private void closeTab(int index) {
        if (index < 0 || index >= tabs.size()) return;
        Tab closing = tabs.remove(index);
        if (closing.session != null) closing.session.close();
        if (tabs.isEmpty()) {
            active = 0;
            addTab(HOME);
            return;
        }
        if (index < active) active--;
        else if (index == active) active = Math.min(index, tabs.size() - 1);
        showActiveTab();
    }

    private void refreshTabs() {
        if (tabCountView != null) tabCountView.setText(Integer.toString(tabs.size()));
        if (tabStrip == null) return;
        tabStrip.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            final int index = i;
            Tab tab = tabs.get(i);
            TextView chip = label((i == active ? "●  " : "") + shorten(tab.title, 13) + "   ×",
                    11, i == active ? textColor : muted);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setPadding(dp(13), dp(8), dp(13), dp(8));
            chip.setBackground(shape(i == active ? surface2 : surface, 18, i == active ? accent : outline));
            chip.setOnClickListener(v -> {
                if (index == active) closeTab(index);
                else selectTab(index);
            });
            chip.setOnLongClickListener(v -> { showTabOverview(); return true; });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(36));
            p.setMargins(0, 0, dp(7), 0);
            tabStrip.addView(chip, p);
        }
    }

    private String shorten(String value, int max) {
        if (value == null) return "Tab";
        return value.length() > max ? value.substring(0, max - 1) + "…" : value;
    }

    private void submitAddress() {
        String input = address.getText().toString().trim();
        if (input.isEmpty()) return;
        String target = normalizeInput(input);
        navigateTo(target);
        try {
            ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(address.getWindowToken(), 0);
        } catch (Exception ignored) { }
        current().view.requestFocus();
    }

    private String normalizeInput(String input) {
        if (input.matches("(?i)^https?://.*")) return input;
        if (input.contains(" ") || (!input.contains(".") && !input.equalsIgnoreCase("localhost"))) {
            try {
                String engine = prefs().getString("search_engine", "DuckDuckGo");
                String base = "Google".equals(engine) ? "https://www.google.com/search?q="
                        : "Bing".equals(engine) ? "https://www.bing.com/search?q="
                        : "https://duckduckgo.com/?q=";
                return base + URLEncoder.encode(input, "UTF-8");
            } catch (Exception ignored) { return HOME; }
        }
        return "https://" + input;
    }

    private void navigateTo(String uri) {
        if (HOME.equals(uri)) uri = prefs().getString("homepage", HOME);
        if (current() == null) { addTab(uri); return; }
        current().uri = uri;
        if (HOME.equals(uri)) {
            showActiveTab();
            return;
        }
        address.setText(uri);
        current().session.loadUri(uri);
        saveTabs();
    }

    private void reload() {
        if (current() != null) current().session.reload();
    }

    private void goBack() {
        if (current() != null && current().canGoBack) current().session.goBack();
        else Toast.makeText(this, "No previous page", Toast.LENGTH_SHORT).show();
    }

    private void goForward() {
        if (current() != null && current().canGoForward) current().session.goForward();
    }

    private void showMenu() {
        Dialog dialog = new Dialog(this);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(16), dp(18), dp(14));
        panel.setBackground(shape(surface, 26, outline));

        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView mark = label("A", 17, 0xFFFFFFFF);
        mark.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        mark.setBackground(shape(accent, 11, 0));
        heading.addView(mark, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(12), 0, 0, 0);
        TextView title = label("AUREXIS", 14, textColor);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        TextView subtitle = label("Browser menu", 11, muted);
        subtitle.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        names.addView(title);
        names.addView(subtitle);
        heading.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = label("×", 25, muted);
        close.setOnClickListener(v -> dialog.dismiss());
        heading.addView(close, new LinearLayout.LayoutParams(dp(40), dp(40)));
        panel.addView(heading);

        addMenuDivider(panel);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        addMenuTileRow(dialog, grid, new String[]{"＋", "◉"}, new String[]{"New tab", "Private tab"},
                new String[]{"Open a new page", "No saved history"},
                new Runnable[]{() -> addTab(HOME), this::addPrivateTab});
        addMenuTileRow(dialog, grid, new String[]{"☆", "◷"}, new String[]{"Bookmarks", "History"},
                new String[]{"Saved pages", "Recently visited"},
                new Runnable[]{this::showBookmarks, this::showHistory});
        addMenuTileRow(dialog, grid, new String[]{"↓", "⌘"}, new String[]{"Downloads", "Extensions"},
                new String[]{"Downloaded files", "Manage add-ons"},
                new Runnable[]{this::showDownloads, this::showExtensionsInfo});
        addMenuTileRow(dialog, grid, new String[]{"▣", "⚒"}, new String[]{"Passwords", "Browser tools"},
                new String[]{"Encrypted device vault", "Share, copy and cleanup"},
                new Runnable[]{this::unlockPasswordVault, this::showBrowserTools});
        addMenuTileRow(dialog, grid, new String[]{"◐", "⚙"}, new String[]{"Appearance", "Browser settings"},
                new String[]{"Theme and layout", "Privacy and preferences"},
                new Runnable[]{this::chooseTheme, this::showSettings});
        panel.addView(grid);
        TextView version = label("AUREXIS BROWSER 2 · 2.1.0", 10, muted);
        version.setPadding(0, dp(12), 0, dp(2));
        panel.addView(version);

        dialog.setContentView(panel);
        dialog.show();
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            android.view.WindowManager.LayoutParams lp = window.getAttributes();
            lp.width = -1;
            lp.height = -2;
            lp.gravity = Gravity.BOTTOM;
            lp.dimAmount = 0.58f;
            window.setAttributes(lp);
            window.setLayout(-1, -2);
        }
    }

    private void addMenuDivider(LinearLayout panel) {
        View line = new View(this);
        line.setBackgroundColor(outline);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(1));
        p.setMargins(dp(2), dp(9), dp(2), dp(7));
        panel.addView(line, p);
    }

    private void addMenuRow(Dialog dialog, LinearLayout panel, String glyph, String title,
                            String subtitle, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(3), dp(4), dp(3));
        TextView icon = label(glyph, 19, accent);
        icon.setBackground(shape(surface2, 13, 0));
        row.addView(icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(12), 0, 0, 0);
        TextView name = label(title, 14, textColor);
        name.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        TextView detail = label(subtitle, 11, muted);
        detail.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        copy.addView(name);
        copy.addView(detail);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        row.setBackground(shape(surface, 14, 0));
        row.setOnClickListener(v -> {
            dialog.dismiss();
            action.run();
        });
        panel.addView(row, new LinearLayout.LayoutParams(-1, dp(54)));
    }

    private void addMenuTileRow(Dialog dialog, LinearLayout parent, String[] glyphs,
                                 String[] titles, String[] details, Runnable[] actions) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 2; i++) {
            final Runnable action = actions[i];
            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setPadding(dp(12), dp(10), dp(8), dp(9));
            tile.setBackground(shape(surface2, 16, outline));
            TextView icon = label(glyphs[i], 22, accent);
            icon.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
            TextView title = label(titles[i], 13, textColor);
            title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            title.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
            TextView detail = label(details[i], 10, muted);
            detail.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
            tile.addView(icon);
            tile.addView(title);
            tile.addView(detail);
            tile.setOnClickListener(v -> { dialog.dismiss(); action.run(); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(94), 1);
            if (i == 0) p.setMargins(0, 0, dp(7), 0);
            else p.setMargins(dp(7), 0, 0, 0);
            row.addView(tile, p);
        }
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.setMargins(0, 0, 0, dp(8));
        parent.addView(row, rp);
    }

    private void showDownloads() {
        new AlertDialog.Builder(this).setTitle("Downloads")
                .setMessage("No downloads are recorded yet. Download handling is not connected in this build.")
                .setPositiveButton("OK", null).show();
    }

    private void showTabOverview() {
        Dialog dialog = new Dialog(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(14), dp(16), dp(12));
        page.setBackground(shape(bg, 24, outline));

        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label("Tabs (" + tabs.size() + ")", 18, textColor);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        heading.addView(title, new LinearLayout.LayoutParams(0, dp(44), 1));
        TextView add = label("+", 25, accent);
        add.setOnClickListener(v -> { dialog.dismiss(); addTab(HOME); });
        heading.addView(add, new LinearLayout.LayoutParams(dp(42), dp(42)));
        page.addView(heading);

        ScrollView scroll = new ScrollView(this);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < tabs.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < Math.min(i + 2, tabs.size()); j++) {
                final int index = j;
                Tab tab = tabs.get(j);
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(11), dp(10), dp(9), dp(9));
                card.setBackground(shape(j == active ? surface2 : surface, 16, j == active ? accent : outline));
                LinearLayout cardHead = new LinearLayout(this);
                cardHead.setGravity(Gravity.CENTER_VERTICAL);
                TextView site = label(tab.isPrivate ? "Private" : "A", 12, accent);
                site.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
                cardHead.addView(site, new LinearLayout.LayoutParams(0, dp(26), 1));
                TextView close = label("×", 20, muted);
                close.setOnClickListener(v -> {
                    closeTab(index);
                    if (tabs.isEmpty()) { dialog.dismiss(); return; }
                    dialog.dismiss();
                    showTabOverview();
                });
                cardHead.addView(close, new LinearLayout.LayoutParams(dp(28), dp(28)));
                card.addView(cardHead);
                TextView name = label(shorten(tab.title, 22), 13, textColor);
                name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                name.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
                TextView url = label(shorten(tab.uri, 30), 10, muted);
                url.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
                card.addView(name);
                card.addView(url);
                card.setOnClickListener(v -> { dialog.dismiss(); selectTab(index); });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(106), 1);
                if (j == i) cp.setMargins(0, 0, dp(6), dp(8));
                else cp.setMargins(dp(6), 0, 0, dp(8));
                row.addView(card, cp);
            }
            if (row.getChildCount() == 1) {
                View spacer = new View(this);
                row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
            }
            grid.addView(row);
        }
        scroll.addView(grid);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView privateAction = label("＋  New private tab", 14, accent);
        privateAction.setBackground(shape(surface2, 15, outline));
        privateAction.setOnClickListener(v -> { dialog.dismiss(); addPrivateTab(); });
        page.addView(privateAction, new LinearLayout.LayoutParams(-1, dp(48)));
        dialog.setContentView(page);
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dialog.getWindow().setLayout(-1, (int)(getResources().getDisplayMetrics().heightPixels * 0.78));
            dialog.getWindow().setGravity(Gravity.BOTTOM);
        }
    }

    private void chooseTheme() {
        String[] choices = {"Use device setting", "Light", "Dark"};
        new AlertDialog.Builder(this).setTitle("Appearance")
                .setSingleChoiceItems(choices, themeMode, (dialog, which) -> {
                    themeMode = which;
                    prefs().edit().putInt(KEY_THEME, themeMode).apply();
                    dialog.dismiss();
                    resolveColors();
                    getWindow().setStatusBarColor(bg);
                    getWindow().setNavigationBarColor(bg);
                    applySystemBarContrast();
                    buildUI();
                    showActiveTab();
                }).setNegativeButton("Cancel", null).show();
    }

    private void showSettings() {
        Dialog dialog = new Dialog(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(16), dp(18), dp(16));
        page.setBackground(shape(bg, 24, outline));
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = label("‹", 27, textColor);
        back.setOnClickListener(v -> dialog.dismiss());
        heading.addView(back, new LinearLayout.LayoutParams(dp(42), dp(42)));
        TextView title = label("Settings", 19, textColor);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        heading.addView(title, new LinearLayout.LayoutParams(0, dp(42), 1));
        page.addView(heading);
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        addSettingsSection(body, "GENERAL");
        addSettingsRow(body, "Search engine", prefs().getString("search_engine", "DuckDuckGo"), "Choose provider", this::chooseSearchEngine);
        addSettingsRow(body, "Homepage", prefs().getString("homepage", HOME), "Set Home page", this::editHomepage);
        addSettingsRow(body, "Default browser", "Android settings", "Choose AUREXIS for web links",
                () -> openAndroidSettings(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        addSettingsRow(body, "Language", java.util.Locale.getDefault().getDisplayLanguage(), "Uses Android language",
                () -> openAndroidSettings(android.provider.Settings.ACTION_LOCALE_SETTINGS));
        addSettingsSection(body, "PRIVACY & SECURITY");
        addSettingsRow(body, "AUREXIS Shield", "Always on · Strict",
                "Protects normal and private tabs automatically",
                () -> showInfo("AUREXIS Shield",
                        "Always-on protection for every tab:\\n\\n"
                        + "• Strict anti-tracking lists\\n"
                        + "• Third-party tracker-cookie blocking\\n"
                        + "• Tracking-cookie purging\\n"
                        + "• Bounce-tracking protection\\n"
                        + "• Fingerprinting protection\\n"
                        + "• Global Privacy Control signal\\n\\n"
                        + "A separate advertising filter engine is the next stage; this is not yet full cosmetic or network ad blocking."));
        addSettingsRow(body, "Private mode", "Shield + stricter isolation",
                "First-party isolation, private storage and no saved history",
                () -> showInfo("AUREXIS Private",
                        "Private tabs keep AUREXIS Shield enabled and add GeckoView private storage, stricter third-party cookie isolation, fingerprinting protection and email tracker blocking. Private URLs are not written to normal history or restored tabs. Close private tabs when finished."));
        addSettingsRow(body, "Cookies", "Tracker cookies restricted", "Non-tracker site data remains available",
                () -> showInfo("Cookie protection", "Normal tabs block known tracker cookies. Private tabs additionally isolate third-party site data."));
        addSettingsRow(body, "Global Privacy Control", "Enabled", "Send websites a privacy preference signal",
                () -> showInfo("Global Privacy Control", "AUREXIS sends the Global Privacy Control signal where supported. Websites are not guaranteed to honour it."));
        addSettingsRow(body, "Site settings", "Android app permissions", "Review browser permissions",
                () -> openAndroidSettings(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS));
        addSettingsSection(body, "APPEARANCE");
        addSettingsRow(body, "Theme", themeMode == THEME_SYSTEM ? "System" : themeMode == THEME_LIGHT ? "Light" : "Dark",
                "Light, dark or system", this::chooseTheme);
        addSettingsSection(body, "ABOUT");
        addSettingsRow(body, "Browser engine", "Mozilla GeckoView", "ARMv7 · Version 2.1.0",
                () -> showInfo("About AUREXIS", "AUREXIS Browser 2\\nMozilla GeckoView\\nARMv7 (armeabi-v7a)"));
        scroll.addView(body);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        dialog.setContentView(page);
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dialog.getWindow().setLayout(-1, (int)(getResources().getDisplayMetrics().heightPixels * 0.88));
            dialog.getWindow().setGravity(Gravity.BOTTOM);
        }
    }

    private void addSettingsSection(LinearLayout parent, String name) {
        TextView heading = label(name, 11, accent);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        heading.setPadding(dp(4), dp(17), dp(4), dp(7));
        parent.addView(heading);
    }

    private void addSettingsRow(LinearLayout parent, String name, String value, String detail, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setBackground(shape(surface, 13, outline));
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        TextView heading = label(name, 14, textColor);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        TextView sub = label(value + " · " + detail, 10, muted);
        sub.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        copy.addView(heading);
        copy.addView(sub);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(label("›", 22, muted), new LinearLayout.LayoutParams(dp(24), -1));
        row.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, 0, 0, dp(6));
        parent.addView(row, p);
    }

    private void chooseSearchEngine() {
        String[] engines = {"DuckDuckGo", "Google", "Bing"};
        String currentEngine = prefs().getString("search_engine", "DuckDuckGo");
        int selected = java.util.Arrays.asList(engines).indexOf(currentEngine);
        new AlertDialog.Builder(this).setTitle("Search engine")
                .setSingleChoiceItems(engines, Math.max(0, selected), (d, which) -> {
                    prefs().edit().putString("search_engine", engines[which]).apply();
                    d.dismiss();
                    showSettings();
                }).setNegativeButton("Cancel", null).show();
    }

    private void editHomepage() {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setText(prefs().getString("homepage", HOME));
        field.setHint("https://example.com");
        new AlertDialog.Builder(this).setTitle("Homepage").setView(field)
                .setPositiveButton("Save", (d, w) -> {
                    String value = field.getText().toString().trim();
                    if (!value.isEmpty()) prefs().edit().putString("homepage", normalizeInput(value)).apply();
                    showSettings();
                }).setNegativeButton("Cancel", null).show();
    }

    private void openAndroidSettings(String action) {
        try {
            android.content.Intent intent = new android.content.Intent(action);
            if (android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS.equals(action))
                intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "This Android settings page is unavailable", Toast.LENGTH_SHORT).show();
        }
    }

    private void showInfo(String title, String message) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show();
    }

    private void addBookmark() {
        if (current() == null) return;
        if (current().isPrivate) {
            Toast.makeText(this, "Bookmarks are disabled in private mode", Toast.LENGTH_SHORT).show();
            return;
        }
        JSONArray data = new JSONArray();
        try {
            String raw = prefs().getString("bookmarks", "[]");
            data = new JSONArray(raw);
            boolean exists = false;
            for (int i = 0; i < data.length(); i++)
                if (current().uri.equals(data.optJSONObject(i).optString("url"))) exists = true;
            if (!exists) {
                org.json.JSONObject item = new org.json.JSONObject();
                item.put("title", current().title);
                item.put("url", current().uri);
                data.put(item);
                prefs().edit().putString("bookmarks", data.toString()).apply();
                Toast.makeText(this, "Bookmark saved", Toast.LENGTH_SHORT).show();
            } else Toast.makeText(this, "Already bookmarked", Toast.LENGTH_SHORT).show();
        } catch (Exception e) { Toast.makeText(this, "Could not save bookmark", Toast.LENGTH_SHORT).show(); }
    }

    private void showBookmarks() {
        JSONArray data;
        try { data = new JSONArray(prefs().getString("bookmarks", "[]")); }
        catch (Exception e) { data = new JSONArray(); }
        if (data.length() == 0) {
            new AlertDialog.Builder(this).setTitle("Bookmarks").setMessage("No bookmarks saved yet.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        String[] entries = new String[data.length()];
        for (int i = 0; i < data.length(); i++) {
            org.json.JSONObject item = data.optJSONObject(i);
            entries[i] = item.optString("title", "Bookmark") + "\n" + item.optString("url");
        }
        JSONArray finalData = data;
        new AlertDialog.Builder(this).setTitle("Bookmarks").setItems(entries, (d, which) -> {
            navigateTo(finalData.optJSONObject(which).optString("url"));
        }).setNegativeButton("Close", null).show();
    }

    private void addHistory(String uri) {
        if (uri.equals(HOME)) return;
        if (history.isEmpty() || !history.get(history.size() - 1).equals(uri)) history.add(uri);
        while (history.size() > 100) history.remove(0);
        JSONArray array = new JSONArray();
        for (String item : history) array.put(item);
        prefs().edit().putString("history", array.toString()).apply();
    }

    private void showHistory() {
        String raw = prefs().getString("history", "[]");
        JSONArray data;
        try { data = new JSONArray(raw); } catch (Exception e) { data = new JSONArray(); }
        if (data.length() == 0) {
            new AlertDialog.Builder(this).setTitle("History").setMessage("No browsing history yet.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        String[] entries = new String[data.length()];
        for (int i = 0; i < data.length(); i++) entries[i] = data.optString(data.length() - 1 - i);
        new AlertDialog.Builder(this).setTitle("History").setItems(entries, (d, which) -> navigateTo(entries[which]))
                .setNeutralButton("Clear history", (d, w) -> {
                    history.clear();
                    prefs().edit().remove("history").apply();
                    Toast.makeText(this, "History cleared", Toast.LENGTH_SHORT).show();
                }).setNegativeButton("Close", null).show();
    }

    private void restoreTabs() {
        String raw = prefs().getString(KEY_TABS, "[]");
        JSONArray saved;
        try { saved = new JSONArray(raw); } catch (Exception e) { saved = new JSONArray(); }
        active = Math.max(0, Math.min(prefs().getInt(KEY_ACTIVE, 0), Math.max(0, saved.length() - 1)));
        for (int i = 0; i < saved.length() && i < MAX_TABS; i++) {
            String uri = saved.optString(i, HOME);
            if (uri.isEmpty()) uri = HOME;
            Tab tab = new Tab();
            tab.uri = uri;
            // Background tabs remain lightweight until the user selects them.
            tabs.add(tab);
        }
        if (saved.length() == 0) active = 0;
        String oldHistory = prefs().getString("history", "[]");
        try {
            JSONArray h = new JSONArray(oldHistory);
            for (int i = 0; i < h.length(); i++) history.add(h.optString(i));
        } catch (Exception ignored) { }
    }

    private void saveTabs() {
        JSONArray array = new JSONArray();
        int savedActive = 0;
        for (int i = 0; i < tabs.size(); i++) {
            Tab tab = tabs.get(i);
            if (!tab.isPrivate) {
                if (i < active) savedActive++;
                array.put(tab.uri);
            }
        }
        prefs().edit().putString(KEY_TABS, array.toString()).putInt(KEY_ACTIVE, savedActive).apply();
    }

    private void showExtensionsInfo() {
        new AlertDialog.Builder(this).setTitle("Extensions")
                .setMessage("GeckoView supports compatible WebExtensions. Extension installation and management will be exposed here in a dedicated screen.")
                .setPositiveButton("OK", null).show();
    }


    private String joinPermissions(String[] permissions, String[] origins, String[] dataPermissions) {
        StringBuilder out = new StringBuilder();
        if (permissions != null) for (String item : permissions) out.append("• ").append(item).append("\n");
        if (origins != null) for (String item : origins) out.append("• Site access: ").append(item).append("\n");
        if (dataPermissions != null) for (String item : dataPermissions) out.append("• Data: ").append(item).append("\n");
        return out.length() == 0 ? "No additional permissions listed" : out.toString();
    }

    private void showExtensionsInfo() {
        extensions.list().accept(installed -> runOnUiThread(() -> showExtensionsList(installed)));
    }

    private void showExtensionsList(List<WebExtension> installed) {
        ArrayList<WebExtension> items = new ArrayList<>(installed);
        String[] labels = new String[items.size() + 1];
        for (int i = 0; i < items.size(); i++) {
            WebExtension.MetaData m = items.get(i).metaData;
            labels[i] = (m.name == null ? items.get(i).id : m.name) + (m.enabled ? " · Enabled" : " · Disabled");
        }
        labels[items.size()] = "+ Install signed Gecko-compatible XPI";
        new AlertDialog.Builder(this).setTitle("Extensions · " + items.size() + " installed")
                .setItems(labels, (d, which) -> {
                    if (which == items.size()) promptInstallExtension();
                    else manageExtension(items.get(which));
                }).setNeutralButton("Install", (d, w) -> promptInstallExtension())
                .setNegativeButton("Close", null).show();
    }

    private void manageExtension(WebExtension extension) {
        WebExtension.MetaData meta = extension.metaData;
        String name = meta.name == null ? extension.id : meta.name;
        String[] actions = meta.enabled ? new String[]{"Disable", "Uninstall", "Open options"}
                : new String[]{"Enable", "Uninstall", "Open options"};
        new AlertDialog.Builder(this).setTitle(name).setItems(actions, (d, which) -> {
            if (which == 0) {
                (meta.enabled ? extensions.disable(extension, WebExtensionController.EnableSource.USER)
                        : extensions.enable(extension, WebExtensionController.EnableSource.USER))
                        .accept(updated -> runOnUiThread(this::showExtensionsInfo));
            } else if (which == 1) {
                new AlertDialog.Builder(this).setTitle("Remove " + name + "?")
                        .setMessage("The extension and its stored data will be removed.")
                        .setPositiveButton("Remove", (x, y) -> extensions.uninstall(extension)
                                .accept(ignored -> runOnUiThread(this::showExtensionsInfo)))
                        .setNegativeButton("Cancel", null).show();
            } else if (meta.optionsPageUrl != null && !meta.optionsPageUrl.isEmpty()) navigateTo(meta.optionsPageUrl);
            else showInfo(name, "This extension does not expose an options page.");
        }).setNegativeButton("Close", null).show();
    }

    private void promptInstallExtension() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("https://.../signed-extension.xpi");
        new AlertDialog.Builder(this).setTitle("Install WebExtension")
                .setMessage("Only Mozilla-signed Gecko-compatible WebExtensions are supported. Chrome-only extensions and unsigned XPI files will not install.")
                .setView(input).setPositiveButton("Review and install", (d, w) -> {
                    String uri = input.getText().toString().trim();
                    if (!uri.startsWith("https://") || !uri.toLowerCase().endsWith(".xpi")) {
                        showInfo("Invalid extension URL", "Enter an HTTPS URL ending in .xpi."); return;
                    }
                    extensions.install(uri, WebExtensionController.INSTALLATION_METHOD_MANAGER)
                            .accept(extension -> runOnUiThread(() -> {
                                Toast.makeText(this, "Extension installed", Toast.LENGTH_LONG).show();
                                showExtensionsInfo();
                            })).exceptionally(error -> {
                                runOnUiThread(() -> showInfo("Installation failed",
                                        error.getMessage() == null ? "GeckoView rejected this extension." : error.getMessage()));
                                return null;
                            });
                }).setNegativeButton("Cancel", null).show();
    }

    private void unlockPasswordVault() {
        android.app.KeyguardManager keyguard = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (keyguard == null || !keyguard.isDeviceSecure()) {
            showInfo("Secure device lock required", "Set a PIN, password or pattern in Android Settings before using the password vault.");
            return;
        }
        android.content.Intent confirm = keyguard.createConfirmDeviceCredentialIntent(
                "Unlock AUREXIS Password Vault", "Confirm your device lock to access saved passwords");
        if (confirm == null) { showInfo("Vault unavailable", "Android could not start device authentication."); return; }
        startActivityForResult(confirm, REQUEST_VAULT_UNLOCK);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_VAULT_UNLOCK && resultCode == RESULT_OK) showPasswordVault();
    }

    private JSONArray readVault() throws Exception { return new JSONArray(PasswordVault.load(this)); }
    private void writeVault(JSONArray entries) throws Exception { PasswordVault.save(this, entries.toString()); }

    private void showPasswordVault() {
        JSONArray entries;
        try { entries = readVault(); }
        catch (Exception e) { showInfo("Vault error", "Could not decrypt the password vault. Existing data was not changed."); return; }
        String[] labels = new String[entries.length() + 1];
        for (int i = 0; i < entries.length(); i++) {
            org.json.JSONObject item = entries.optJSONObject(i);
            labels[i] = item.optString("site", "Website") + " · " + item.optString("username", "");
        }
        labels[entries.length()] = "+ Save a login";
        JSONArray snapshot = entries;
        new AlertDialog.Builder(this).setTitle("Password Vault · " + entries.length)
                .setItems(labels, (d, which) -> {
                    if (which == snapshot.length()) showSaveLogin();
                    else showVaultEntry(snapshot, which);
                }).setNeutralButton("Generate password", (d, w) -> showGeneratedPassword())
                .setNegativeButton("Lock", null).show();
    }

    private void showSaveLogin() {
        LinearLayout form = new LinearLayout(this);
        form.setPadding(dp(18), dp(8), dp(18), 0);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText site = new EditText(this); site.setSingleLine(true); site.setHint("Website");
        EditText username = new EditText(this); username.setSingleLine(true); username.setHint("Username or email");
        EditText password = new EditText(this); password.setSingleLine(true); password.setHint("Password"); password.setInputType(129);
        form.addView(site); form.addView(username); form.addView(password);
        new AlertDialog.Builder(this).setTitle("Save login").setView(form)
                .setPositiveButton("Encrypt and save", (d, w) -> {
                    String s = site.getText().toString().trim(), u = username.getText().toString(), p = password.getText().toString();
                    if (s.isEmpty() || u.isEmpty() || p.isEmpty()) { showInfo("Missing details", "Website, username and password are required."); return; }
                    try {
                        JSONArray all = readVault();
                        org.json.JSONObject item = new org.json.JSONObject();
                        item.put("site", s); item.put("username", u); item.put("password", p);
                        all.put(item); writeVault(all);
                        Toast.makeText(this, "Login encrypted and saved", Toast.LENGTH_SHORT).show();
                        showPasswordVault();
                    } catch (Exception e) { showInfo("Save failed", "The encrypted vault could not be updated."); }
                }).setNegativeButton("Cancel", null).show();
    }

    private void showVaultEntry(JSONArray entries, int index) {
        org.json.JSONObject item = entries.optJSONObject(index);
        if (item == null) return;
        new AlertDialog.Builder(this).setTitle(item.optString("site", "Saved login"))
                .setMessage(item.optString("username", "") + "\nPassword: ••••••••")
                .setItems(new String[]{"Copy username", "Copy password", "Delete login"}, (d, which) -> {
                    if (which < 2) {
                        String value = item.optString(which == 0 ? "username" : "password");
                        android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("AUREXIS credential", value));
                        Toast.makeText(this, which == 0 ? "Username copied" : "Password copied", Toast.LENGTH_SHORT).show();
                    } else {
                        entries.remove(index);
                        try { writeVault(entries); showPasswordVault(); }
                        catch (Exception e) { showInfo("Delete failed", "Could not update encrypted vault."); }
                    }
                }).setNegativeButton("Back", (d, w) -> showPasswordVault()).show();
    }

    private void showGeneratedPassword() {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%*-_";
        java.security.SecureRandom random = new java.security.SecureRandom();
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < 20; i++) value.append(alphabet.charAt(random.nextInt(alphabet.length())));
        EditText output = new EditText(this); output.setText(value.toString()); output.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this).setTitle("Generated password").setView(output)
                .setPositiveButton("Copy", (d, w) -> {
                    android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Generated password", output.getText()));
                    Toast.makeText(this, "Password copied", Toast.LENGTH_SHORT).show();
                }).setNegativeButton("Close", null).show();
    }

    private void showBrowserTools() {
        String page = current() == null ? "" : current().uri;
        new AlertDialog.Builder(this).setTitle("Browser tools")
                .setItems(new String[]{"Share current page", "Copy page address", "Clear browsing history", "Generate secure password", "Open browser settings"}, (d, which) -> {
                    if (which == 0 && !page.isEmpty()) {
                        android.content.Intent share = new android.content.Intent(android.content.Intent.ACTION_SEND);
                        share.setType("text/plain"); share.putExtra(android.content.Intent.EXTRA_TEXT, page);
                        startActivity(android.content.Intent.createChooser(share, "Share page"));
                    } else if (which == 1 && !page.isEmpty()) {
                        android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Page address", page));
                        Toast.makeText(this, "Address copied", Toast.LENGTH_SHORT).show();
                    } else if (which == 2) {
                        history.clear(); prefs().edit().remove("history").apply();
                        Toast.makeText(this, "Browsing history cleared", Toast.LENGTH_SHORT).show();
                    } else if (which == 3) showGeneratedPassword();
                    else if (which == 4) showSettings();
                }).setNegativeButton("Close", null).show();
    }

    @Override protected void onPause() {
        if (current() != null && current().session != null) current().session.setActive(false);
        saveTabs();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (current() != null) {
            ensureSession(current());
            current().session.setActive(true);
        }
    }

    @Override public void onBackPressed() {
        if (current() != null && current().canGoBack) current().session.goBack();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        saveTabs();
        for (Tab tab : tabs) if (tab.session != null) tab.session.close();
        tabs.clear();
        super.onDestroy();
    }
}