package ps.reso.instaeclipse.mods.location;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;

import org.json.JSONArray;
import org.json.JSONObject;
import org.osmdroid.config.Configuration;
import org.osmdroid.events.MapListener;
import org.osmdroid.events.ScrollEvent;
import org.osmdroid.events.ZoomEvent;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ps.reso.instaeclipse.R;

/**
 * Full-screen OpenStreetMap picker for the coordinates the GPS spoof reports to Instagram.
 *
 * <ul>
 *   <li>Search (Nominatim) lists up to six matches; pasted "lat, lng" coordinates jump
 *   straight to the point.</li>
 *   <li>When the map settles, the place under the pin is named via reverse geocoding (debounced
 *   to respect Nominatim's one-request-per-second policy).</li>
 *   <li>Recently used places show as chips; the confirmed place is saved with its name and
 *   pushed to Instagram through {@link LocationPresets#applyFromCompanion}.</li>
 * </ul>
 */
public class LocationPickerActivity extends AppCompatActivity {
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(ps.reso.instaeclipse.ui.glass.Appearance.wrapBase(base));
    }


    public static final String EXTRA_LAT = "lat";
    public static final String EXTRA_LNG = "lng";
    public static final String RESULT_LAT = "result_lat";
    public static final String RESULT_LNG = "result_lng";

    private static final String STATE_SEARCH = "loc_search";
    private static final String STATE_CENTER_LAT = "loc_center_lat";
    private static final String STATE_CENTER_LNG = "loc_center_lng";
    private static final String STATE_ZOOM = "loc_zoom";
    private static final String STATE_LABEL = "loc_label";
    private static final String STATE_LABEL_LOCKED = "loc_label_locked";
    private static final String STATE_RESULTS = "loc_results";

    private static final long REVERSE_DELAY_MS = 900;

    private MapView map;
    private TextView placeName;
    private TextView coordText;
    private TextInputEditText searchInput;
    private CircularProgressIndicator searchProgress;
    private MaterialCardView resultsCard;
    private LinearLayout resultsList;

    private final Handler main = new Handler(Looper.getMainLooper());
    private static final int MAX_RESPONSE_CHARS = 512 * 1024;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();

    /** Name of the place under the pin; empty until reverse geocoding answers. */
    private String currentLabel = "";
    /** Set when the pin was placed from a named source (search hit / recent chip). */
    private boolean labelLocked;
    /** Last Nominatim hits shown in the results card; kept so rotation can rebuild the rows. */
    private JSONArray lastResults;
    private final Runnable reverseTask = this::reverseGeocodeCenter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ps.reso.instaeclipse.ui.glass.Appearance.applyNightMode(this);
        ps.reso.instaeclipse.ui.glass.Appearance.applyTheme(this);
        super.onCreate(savedInstanceState);
        ps.reso.instaeclipse.ui.glass.Appearance.apply(this);

        try {
            SharedPreferences prefs = getApplicationContext()
                    .getSharedPreferences(getApplicationContext().getPackageName() + "_preferences", MODE_PRIVATE);
            Configuration.getInstance().load(getApplicationContext(), prefs);
            Configuration.getInstance().setUserAgentValue(getPackageName());
        } catch (Throwable ignored) {}

        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_location_picker);
        ps.reso.instaeclipse.ui.glass.Appearance.applySystemBars(this);
        applyEdgeToEdgeInsets();

        map = findViewById(R.id.map);
        placeName = findViewById(R.id.place_name);
        coordText = findViewById(R.id.coord_text);
        searchInput = findViewById(R.id.search_input);
        searchProgress = findViewById(R.id.search_progress);
        resultsCard = findViewById(R.id.results_card);
        resultsList = findViewById(R.id.results_list);
        ImageButton back = findViewById(R.id.btn_back);
        ImageButton clearBtn = findViewById(R.id.search_clear);
        MaterialButton useBtn = findViewById(R.id.btn_use);

        back.setOnClickListener(v -> finish());

        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
            String q = v.getText() != null ? v.getText().toString().trim() : "";
            if (!q.isEmpty()) onSearch(q);
            return true;
        });
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                boolean empty = s == null || s.length() == 0;
                clearBtn.setVisibility(empty ? View.GONE : View.VISIBLE);
                if (empty) resultsCard.setVisibility(View.GONE);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        clearBtn.setOnClickListener(v -> {
            searchInput.setText("");
            searchInput.requestFocus();
        });

        map.setTileSource(TileSourceFactory.MAPNIK);
        map.setMultiTouchControls(true);
        map.getController().setZoom(15.0);

        double startLat = getIntent().getDoubleExtra(EXTRA_LAT, 0.0);
        double startLng = getIntent().getDoubleExtra(EXTRA_LNG, 0.0);
        if (!LocationPresets.valid(startLat, startLng)) {
            startLat = 41.0082; // Istanbul as a neutral first view
            startLng = 28.9784;
            map.getController().setZoom(11.0);
        }
        map.getController().setCenter(new GeoPoint(startLat, startLng));
        if (savedInstanceState != null && savedInstanceState.containsKey(STATE_CENTER_LAT)) {
            // Rotation: put the map and its label back where the user left them,
            // before onCenterChanged() would schedule a fresh reverse geocode.
            double lat = savedInstanceState.getDouble(STATE_CENTER_LAT, startLat);
            double lng = savedInstanceState.getDouble(STATE_CENTER_LNG, startLng);
            map.getController().setCenter(new GeoPoint(lat, lng));
            map.getController().setZoom(savedInstanceState.getDouble(STATE_ZOOM, map.getZoomLevel()));
            currentLabel = savedInstanceState.getString(STATE_LABEL, "");
            labelLocked = savedInstanceState.getBoolean(STATE_LABEL_LOCKED, false);
            if (!currentLabel.isEmpty()) placeName.setText(currentLabel);
        }
        onCenterChanged();

        map.addMapListener(new MapListener() {
            @Override public boolean onScroll(ScrollEvent e) { onCenterChanged(); return false; }
            @Override public boolean onZoom(ZoomEvent e) { onCenterChanged(); return false; }
        });

        // Only a finger on the map releases a name that came from search or a recent chip;
        // programmatic animateTo() also fires scroll events.
        map.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                labelLocked = false;
                resultsCard.setVisibility(View.GONE);
            }
            return false;
        });

        buildRecentChips();

        if (savedInstanceState != null) {
            String savedSearch = savedInstanceState.getString(STATE_SEARCH);
            if (savedSearch != null && !savedSearch.isEmpty()) searchInput.setText(savedSearch);
            String savedResults = savedInstanceState.getString(STATE_RESULTS);
            if (savedResults != null) {
                try {
                    JSONArray arr = new JSONArray(savedResults);
                    if (arr.length() > 0) showResults(arr);
                } catch (Throwable ignored) {
                    // Corrupt saved state: start from the plain map instead.
                }
            }
        }

        useBtn.setOnClickListener(v -> {
            GeoPoint c = (GeoPoint) map.getMapCenter();
            LocationPresets.Preset picked = new LocationPresets.Preset(c.getLatitude(), c.getLongitude(), currentLabel);
            LocationPresets.applyFromCompanion(this, picked);
            Intent data = new Intent();
            data.putExtra(RESULT_LAT, picked.lat);
            data.putExtra(RESULT_LNG, picked.lng);
            setResult(RESULT_OK, data);
            finish();
        });
    }

    // ---- map ------------------------------------------------------------------------------

    private void onCenterChanged() {
        GeoPoint c = (GeoPoint) map.getMapCenter();
        coordText.setText(LocationPresets.coords(c.getLatitude(), c.getLongitude()));
        if (labelLocked) return;
        currentLabel = "";
        placeName.setText(R.string.loc_picker_locating);
        main.removeCallbacks(reverseTask);
        main.postDelayed(reverseTask, REVERSE_DELAY_MS);
    }

    private void moveTo(double lat, double lng, String label) {
        labelLocked = label != null && !label.isEmpty();
        currentLabel = labelLocked ? label : "";
        if (labelLocked) placeName.setText(label);
        map.getController().setZoom(16.0);
        map.getController().animateTo(new GeoPoint(lat, lng));
        coordText.setText(LocationPresets.coords(lat, lng));
        if (!labelLocked) onCenterChanged();
    }

    /** The map runs under the system bars; the floating chrome keeps clear of them. */
    private void applyEdgeToEdgeInsets() {
        View top = findViewById(R.id.loc_top_panel);
        View card = findViewById(R.id.loc_place_card);
        final int topBase = top.getPaddingTop();
        final int cardBase = ((android.view.ViewGroup.MarginLayoutParams) card.getLayoutParams()).bottomMargin;
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.loc_root), (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars()
                            | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            int ime = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom;
            top.setPadding(bars.left + dp16(), topBase + bars.top,
                    bars.right + dp16(), top.getPaddingBottom());
            android.view.ViewGroup.MarginLayoutParams lp =
                    (android.view.ViewGroup.MarginLayoutParams) card.getLayoutParams();
            lp.bottomMargin = cardBase + Math.max(bars.bottom, ime);
            lp.leftMargin = Math.round(12 * getResources().getDisplayMetrics().density) + bars.left;
            lp.rightMargin = Math.round(12 * getResources().getDisplayMetrics().density) + bars.right;
            card.setLayoutParams(lp);
            return insets;
        });
    }

    private int dp16() {
        return Math.round(16 * getResources().getDisplayMetrics().density);
    }

    // ---- recent places ---------------------------------------------------------------------

    private void buildRecentChips() {
        ChipGroup group = findViewById(R.id.recent_chips);
        HorizontalScrollView scroll = findViewById(R.id.recent_scroll);
        List<LocationPresets.Preset> recent = LocationPresets.parse(
                ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(this).getString("spoofRecent", ""));
        group.removeAllViews();
        for (LocationPresets.Preset p : recent) {
            Chip chip = (Chip) getLayoutInflater().inflate(R.layout.item_location_recent_chip, group, false);
            chip.setText(shorten(p.title()));
            chip.setChipIconResource(R.drawable.ic_timer);
            chip.setChipIconVisible(true);
            chip.setOnClickListener(v -> moveTo(p.lat, p.lng, p.label));
            group.addView(chip);
        }
        scroll.setVisibility(recent.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static String shorten(String s) {
        int comma = s.indexOf(',');
        String first = comma > 0 ? s.substring(0, comma) : s;
        return first.length() > 28 ? first.substring(0, 27) + "…" : first;
    }

    // ---- search ----------------------------------------------------------------------------

    private void onSearch(String query) {
        hideKeyboard();
        double[] coords = LocationPresets.parseCoordinates(query);
        if (coords != null) {
            resultsCard.setVisibility(View.GONE);
            moveTo(coords[0], coords[1], null);
            return;
        }
        searchProgress.setVisibility(View.VISIBLE);
        ioExecutor.execute(() -> {
            try {
                JSONArray arr = new JSONArray(fetch("https://nominatim.openstreetmap.org/search?format=json&limit=6&q="
                        + URLEncoder.encode(query, "UTF-8")));
                main.post(() -> { if (alive()) showResults(arr); });
            } catch (Throwable t) {
                main.post(() -> {
                    if (!alive()) return;
                    searchProgress.setVisibility(View.GONE);
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(this, getString(R.string.loc_picker_search_error, String.valueOf(t.getMessage())),
                            Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void showResults(JSONArray arr) {
        lastResults = arr;
        searchProgress.setVisibility(View.GONE);
        resultsList.removeAllViews();
        if (arr.length() == 0) {
            resultsCard.setVisibility(View.GONE);
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(this, R.string.loc_picker_search_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            double lat = o.optDouble("lat"), lng = o.optDouble("lon");
            String name = o.optString("display_name", "");
            if (!LocationPresets.valid(lat, lng)) continue;

            View row = inflater.inflate(android.R.layout.simple_list_item_2, resultsList, false);
            TextView t1 = row.findViewById(android.R.id.text1);
            TextView t2 = row.findViewById(android.R.id.text2);
            int comma = name.indexOf(',');
            t1.setText(comma > 0 ? name.substring(0, comma) : name);
            t2.setText(comma > 0 ? name.substring(comma + 1).trim() : LocationPresets.coords(lat, lng));
            t1.setTextAppearance(R.style.TextAppearance_IE_Body);
            t1.setTextColor(com.google.android.material.color.MaterialColors.getColor(t1,
                    com.google.android.material.R.attr.colorOnSurface));
            t2.setTextAppearance(R.style.TextAppearance_IE_Footnote);
            t2.setTextColor(com.google.android.material.color.MaterialColors.getColor(t2,
                    com.google.android.material.R.attr.colorOnSurfaceVariant));
            t1.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            t2.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            t2.setMaxLines(1);
            t2.setEllipsize(android.text.TextUtils.TruncateAt.END);
            int pad = Math.round(getResources().getDisplayMetrics().density * 20);
            row.setPaddingRelative(pad, row.getPaddingTop(), pad, row.getPaddingBottom());
            row.setBackgroundResource(resolveSelectable());
            row.setOnClickListener(v -> {
                resultsCard.setVisibility(View.GONE);
                moveTo(lat, lng, name);
            });
            resultsList.addView(row);
        }
        resultsCard.setVisibility(View.VISIBLE);
    }

    private int resolveSelectable() {
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }

    // ---- reverse geocoding -------------------------------------------------------------------

    private void reverseGeocodeCenter() {
        GeoPoint c = (GeoPoint) map.getMapCenter();
        double lat = c.getLatitude(), lng = c.getLongitude();
        ioExecutor.execute(() -> {
            String name = "";
            try {
                JSONObject o = new JSONObject(fetch(String.format(Locale.US,
                        "https://nominatim.openstreetmap.org/reverse?format=json&zoom=16&lat=%.6f&lon=%.6f", lat, lng)));
                name = o.optString("display_name", "");
            } catch (Throwable ignored) {
                // offline or rate-limited: coordinates are shown instead
            }
            String result = name;
            main.post(() -> {
                if (!alive()) return;
                GeoPoint now = (GeoPoint) map.getMapCenter();
                if (labelLocked || Math.abs(now.getLatitude() - lat) > 1e-6 || Math.abs(now.getLongitude() - lng) > 1e-6) {
                    return; // the map moved on since this request
                }
                currentLabel = result;
                placeName.setText(result.isEmpty() ? getString(R.string.loc_picker_unnamed) : result);
            });
        });
    }

    private String fetch(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", getPackageName() + "/1.0 (LocationPicker)");
            conn.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag() + ",en;q=0.5");
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"))) {
                char[] buf = new char[4096];
                int n;
                while ((n = r.read(buf)) != -1) {
                    sb.append(buf, 0, n);
                    // Nominatim answers are a few KB; never buffer an unbounded body in memory.
                    if (sb.length() > MAX_RESPONSE_CHARS) throw new java.io.IOException("response too large");
                }
            }
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null && searchInput != null) imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (searchInput != null && searchInput.getText() != null) {
            outState.putString(STATE_SEARCH, searchInput.getText().toString());
        }
        if (map != null) {
            GeoPoint c = (GeoPoint) map.getMapCenter();
            outState.putDouble(STATE_CENTER_LAT, c.getLatitude());
            outState.putDouble(STATE_CENTER_LNG, c.getLongitude());
            outState.putDouble(STATE_ZOOM, map.getZoomLevel());
        }
        outState.putString(STATE_LABEL, currentLabel);
        outState.putBoolean(STATE_LABEL_LOCKED, labelLocked);
        if (lastResults != null && resultsCard != null
                && resultsCard.getVisibility() == View.VISIBLE) {
            // Keep only what the rows are rebuilt from; the full payload is waste.
            try {
                JSONArray compact = new JSONArray();
                for (int i = 0; i < lastResults.length(); i++) {
                    JSONObject o = lastResults.optJSONObject(i);
                    if (o == null) continue;
                    JSONObject row = new JSONObject();
                    row.put("lat", o.optDouble("lat"));
                    row.put("lon", o.optDouble("lon"));
                    row.put("display_name", o.optString("display_name", ""));
                    compact.put(row);
                }
                outState.putString(STATE_RESULTS, compact.toString());
            } catch (Throwable ignored) {
                // No results survive this rotation.
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (map != null) map.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (map != null) map.onPause();
    }

    /** Worker results can arrive after the user left the picker (HTTP ignores interrupts). */
    private boolean alive() {
        return !isFinishing() && !isDestroyed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        main.removeCallbacksAndMessages(null);
        try { ioExecutor.shutdownNow(); } catch (Throwable ignored) {}
    }
}
