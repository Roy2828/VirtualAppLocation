package io.virtualapp.location;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.MenuItem;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.virtualapp.R;
import io.virtualapp.abs.ui.VActivity;

/**
 * Interactive map & manual coordinate picker for virtual location.
 * Supports WGS-84, GCJ-02 (AMap/Tencent), and BD-09 (Baidu) coordinate conversion,
 * always returning standard WGS-84 coordinates for Android LocationManager.
 */
public class LocationPickerActivity extends VActivity {

    public static final String EXTRA_LATITUDE = "extra_latitude";
    public static final String EXTRA_LONGITUDE = "extra_longitude";
    public static final String EXTRA_ALTITUDE = "extra_altitude";
    public static final String EXTRA_ACCURACY = "extra_accuracy";
    public static final String EXTRA_LABEL = "extra_label";
    public static final String EXTRA_TITLE = "extra_title";

    private static final double DEFAULT_LAT = 39.908722;
    private static final double DEFAULT_LNG = 116.397499;

    private static final LocationStorage.SavedLocation[] PRESET_LOCATIONS = new LocationStorage.SavedLocation[]{
            new LocationStorage.SavedLocation("北京·天安门", 39.908722, 116.397499, 43.0, 8.0f),
            new LocationStorage.SavedLocation("上海·东方明珠", 31.239688, 121.499755, 12.0, 8.0f),
            new LocationStorage.SavedLocation("广州·广州塔", 23.106470, 113.324460, 18.0, 8.0f),
            new LocationStorage.SavedLocation("深圳·市民中心", 22.543096, 114.057865, 22.0, 8.0f),
            new LocationStorage.SavedLocation("杭州·西湖", 30.243048, 120.149982, 15.0, 8.0f),
            new LocationStorage.SavedLocation("成都·天府广场", 30.657349, 104.065837, 500.0, 8.0f),
            new LocationStorage.SavedLocation("武汉·黄鹤楼", 30.544638, 114.302429, 60.0, 8.0f),
            new LocationStorage.SavedLocation("香港·中环", 22.281944, 114.158056, 15.0, 8.0f),
            new LocationStorage.SavedLocation("Tokyo · Shibuya", 35.659517, 139.700464, 30.0, 8.0f),
            new LocationStorage.SavedLocation("New York · Times Square", 40.758896, -73.985130, 15.0, 8.0f)
    };

    private WebView mWebView;
    private EditText mSearchEdit;
    private EditText mLatEdit;
    private EditText mLngEdit;
    private EditText mLabelEdit;
    private EditText mAltitudeEdit;
    private EditText mAccuracyEdit;
    private Spinner mCoordTypeSpinner;

    private double mWgsLat = DEFAULT_LAT;
    private double mWgsLng = DEFAULT_LNG;
    private int mCoordType = CoordTransform.TYPE_WGS84;
    private boolean mMapReady = false;

    public static void startForResult(Activity activity, int requestCode, String title,
                                      double lat, double lng, double altitude, float accuracy, String label) {
        Intent intent = new Intent(activity, LocationPickerActivity.class);
        intent.putExtra(EXTRA_TITLE, title);
        intent.putExtra(EXTRA_LATITUDE, lat);
        intent.putExtra(EXTRA_LONGITUDE, lng);
        intent.putExtra(EXTRA_ALTITUDE, altitude);
        intent.putExtra(EXTRA_ACCURACY, accuracy);
        intent.putExtra(EXTRA_LABEL, label);
        activity.startActivityForResult(intent, requestCode);
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_location_picker);

        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
            String title = getIntent().getStringExtra(EXTRA_TITLE);
            if (!TextUtils.isEmpty(title)) {
                actionBar.setTitle(title);
            } else {
                actionBar.setTitle(R.string.location_picker_title);
            }
        }

        mWebView = findViewById(R.id.web_map);
        mSearchEdit = findViewById(R.id.et_search);
        mLatEdit = findViewById(R.id.et_latitude);
        mLngEdit = findViewById(R.id.et_longitude);
        mLabelEdit = findViewById(R.id.et_label);
        mAltitudeEdit = findViewById(R.id.et_altitude);
        mAccuracyEdit = findViewById(R.id.et_accuracy);
        mCoordTypeSpinner = findViewById(R.id.spinner_coord_type);

        Button searchBtn = findViewById(R.id.btn_search);
        Button presetsBtn = findViewById(R.id.btn_presets);
        Button locateBtn = findViewById(R.id.btn_preview_on_map);
        Button confirmBtn = findViewById(R.id.btn_confirm);

        double initLat = getIntent().getDoubleExtra(EXTRA_LATITUDE, 0.0);
        double initLng = getIntent().getDoubleExtra(EXTRA_LONGITUDE, 0.0);
        double initAlt = getIntent().getDoubleExtra(EXTRA_ALTITUDE, 10.0);
        float initAcc = getIntent().getFloatExtra(EXTRA_ACCURACY, 8.0f);
        String initLabel = getIntent().getStringExtra(EXTRA_LABEL);

        if (initLat != 0.0 || initLng != 0.0) {
            mWgsLat = initLat;
            mWgsLng = initLng;
        }
        mAltitudeEdit.setText(String.format(Locale.US, "%.1f", initAlt));
        mAccuracyEdit.setText(String.format(Locale.US, "%.1f", initAcc > 0 ? initAcc : 8.0f));
        if (!TextUtils.isEmpty(initLabel)) {
            mLabelEdit.setText(initLabel);
        }

        setupCoordSpinner();
        updateCoordinateFieldsFromWgs();
        setupWebView();

        searchBtn.setOnClickListener(v -> performSearch());
        mSearchEdit.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch();
                return true;
            }
            return false;
        });
        presetsBtn.setOnClickListener(v -> showPresetsAndHistoryDialog());
        locateBtn.setOnClickListener(v -> {
            if (parseInputsToWgs()) {
                moveMapToWgs(15);
            }
        });
        confirmBtn.setOnClickListener(v -> confirmSelection());
    }

    private void setupCoordSpinner() {
        String[] types = new String[]{
                getString(R.string.location_coord_wgs84),
                getString(R.string.location_coord_gcj02),
                getString(R.string.location_coord_bd09)
        };
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, types);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mCoordTypeSpinner.setAdapter(adapter);
        mCoordTypeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (mCoordType != position) {
                    parseInputsToWgsQuietly();
                    mCoordType = position;
                    updateCoordinateFieldsFromWgs();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        WebSettings settings = mWebView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setAllowFileAccess(true);
        mWebView.setWebViewClient(new WebViewClient());
        mWebView.setWebChromeClient(new WebChromeClient());
        mWebView.addJavascriptInterface(new MapJsBridge(), "AndroidBridge");
        mWebView.loadUrl("file:///android_asset/location_picker.html");
    }

    private class MapJsBridge {
        @JavascriptInterface
        public void onMapReady() {
            runOnUiThread(() -> {
                mMapReady = true;
                moveMapToWgs(14);
            });
        }

        @JavascriptInterface
        public void onLocationPicked(double lat, double lng) {
            runOnUiThread(() -> {
                mWgsLat = lat;
                mWgsLng = lng;
                updateCoordinateFieldsFromWgs();
            });
        }
    }

    private void updateCoordinateFieldsFromWgs() {
        double[] display = CoordTransform.fromWgs84(mWgsLat, mWgsLng, mCoordType);
        mLatEdit.setText(String.format(Locale.US, "%.6f", display[0]));
        mLngEdit.setText(String.format(Locale.US, "%.6f", display[1]));
    }

    private void moveMapToWgs(int zoom) {
        if (!mMapReady || mWebView == null) {
            return;
        }
        String js = String.format(Locale.US, "javascript:setLocationWgs84(%.6f, %.6f, %d)", mWgsLat, mWgsLng, zoom);
        mWebView.evaluateJavascript(js, null);
    }

    private void parseInputsToWgsQuietly() {
        try {
            double lat = Double.parseDouble(mLatEdit.getText().toString().trim());
            double lng = Double.parseDouble(mLngEdit.getText().toString().trim());
            if (isValidLatLng(lat, lng)) {
                double[] wgs = CoordTransform.toWgs84(lat, lng, mCoordType);
                mWgsLat = wgs[0];
                mWgsLng = wgs[1];
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean parseInputsToWgs() {
        try {
            double lat = Double.parseDouble(mLatEdit.getText().toString().trim());
            double lng = Double.parseDouble(mLngEdit.getText().toString().trim());
            if (!isValidLatLng(lat, lng)) {
                Toast.makeText(this, R.string.location_invalid_coords, Toast.LENGTH_SHORT).show();
                return false;
            }
            double[] wgs = CoordTransform.toWgs84(lat, lng, mCoordType);
            mWgsLat = wgs[0];
            mWgsLng = wgs[1];
            return true;
        } catch (Throwable e) {
            Toast.makeText(this, R.string.location_invalid_coords, Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private boolean isValidLatLng(double lat, double lng) {
        return !Double.isNaN(lat) && !Double.isNaN(lng)
                && lat >= -90.0 && lat <= 90.0
                && lng >= -180.0 && lng <= 180.0;
    }

    private void performSearch() {
        String query = mSearchEdit.getText().toString().trim();
        if (TextUtils.isEmpty(query)) {
            return;
        }
        // Check direct "lat,lng" or "lat lng" input first
        String normalized = query.replace('，', ',').replaceAll("\\s+", ",");
        String[] parts = normalized.split(",");
        if (parts.length == 2) {
            try {
                double lat = Double.parseDouble(parts[0].trim());
                double lng = Double.parseDouble(parts[1].trim());
                if (isValidLatLng(lat, lng)) {
                    double[] wgs = CoordTransform.toWgs84(lat, lng, mCoordType);
                    mWgsLat = wgs[0];
                    mWgsLng = wgs[1];
                    updateCoordinateFieldsFromWgs();
                    moveMapToWgs(15);
                    return;
                }
            } catch (NumberFormatException ignored) {
            }
        }

        Toast.makeText(this, R.string.location_searching, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                String urlStr = "https://nominatim.openstreetmap.org/search?format=json&limit=6&q="
                        + URLEncoder.encode(query, "UTF-8");
                conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setRequestProperty("User-Agent", "VirtualXposed-LocationPicker/1.0");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                int code = conn.getResponseCode();
                if (code != 200) {
                    throw new RuntimeException("HTTP " + code);
                }
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                reader.close();
                JSONArray array = new JSONArray(sb.toString());
                List<LocationStorage.SavedLocation> results = new ArrayList<>();
                for (int i = 0; i < array.length(); i++) {
                    JSONObject obj = array.optJSONObject(i);
                    if (obj == null) continue;
                    String displayName = obj.optString("display_name", "");
                    double lat = Double.parseDouble(obj.optString("lat", "0"));
                    double lng = Double.parseDouble(obj.optString("lon", "0"));
                    results.add(new LocationStorage.SavedLocation(displayName, lat, lng, 10.0, 8.0f));
                }
                runOnUiThread(() -> showSearchResults(results));
            } catch (Throwable e) {
                runOnUiThread(() -> Toast.makeText(this, R.string.location_search_failed, Toast.LENGTH_SHORT).show());
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }).start();
    }

    private void showSearchResults(List<LocationStorage.SavedLocation> results) {
        if (isFinishing()) {
            return;
        }
        if (results.isEmpty()) {
            Toast.makeText(this, R.string.location_search_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        String[] titles = new String[results.size()];
        for (int i = 0; i < results.size(); i++) {
            titles[i] = results.get(i).label;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.location_search_results)
                .setItems(titles, (dialog, which) -> applySavedLocation(results.get(which)))
                .show();
    }

    private void showPresetsAndHistoryDialog() {
        List<LocationStorage.SavedLocation> all = new ArrayList<>();
        List<LocationStorage.SavedLocation> history = LocationStorage.getHistory(this);
        all.addAll(history);
        for (LocationStorage.SavedLocation preset : PRESET_LOCATIONS) {
            all.add(preset);
        }
        String[] labels = new String[all.size()];
        for (int i = 0; i < all.size(); i++) {
            String prefix = i < history.size() ? "[历史] " : "[常用] ";
            labels[i] = prefix + all.get(i).getDisplayText();
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.location_presets_title)
                .setItems(labels, (dialog, which) -> applySavedLocation(all.get(which)))
                .show();
    }

    private void applySavedLocation(LocationStorage.SavedLocation item) {
        mWgsLat = item.latitude;
        mWgsLng = item.longitude;
        updateCoordinateFieldsFromWgs();
        if (!TextUtils.isEmpty(item.label)) {
            mLabelEdit.setText(item.label);
        }
        mAltitudeEdit.setText(String.format(Locale.US, "%.1f", item.altitude));
        mAccuracyEdit.setText(String.format(Locale.US, "%.1f", item.accuracy > 0 ? item.accuracy : 8.0f));
        moveMapToWgs(15);
    }

    private void confirmSelection() {
        if (!parseInputsToWgs()) {
            return;
        }
        double altitude = 10.0;
        float accuracy = 8.0f;
        try {
            String altStr = mAltitudeEdit.getText().toString().trim();
            if (!TextUtils.isEmpty(altStr)) {
                altitude = Double.parseDouble(altStr);
            }
        } catch (Throwable ignored) {
        }
        try {
            String accStr = mAccuracyEdit.getText().toString().trim();
            if (!TextUtils.isEmpty(accStr)) {
                accuracy = Float.parseFloat(accStr);
                if (accuracy <= 0f) {
                    accuracy = 8.0f;
                }
            }
        } catch (Throwable ignored) {
        }
        String label = mLabelEdit.getText().toString().trim();

        LocationStorage.addHistory(this, new LocationStorage.SavedLocation(label, mWgsLat, mWgsLng, altitude, accuracy));

        Intent data = new Intent();
        data.putExtra(EXTRA_LATITUDE, mWgsLat);
        data.putExtra(EXTRA_LONGITUDE, mWgsLng);
        data.putExtra(EXTRA_ALTITUDE, altitude);
        data.putExtra(EXTRA_ACCURACY, accuracy);
        data.putExtra(EXTRA_LABEL, label);
        setResult(RESULT_OK, data);
        finish();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onDestroy() {
        if (mWebView != null) {
            mWebView.removeJavascriptInterface("AndroidBridge");
            mWebView.destroy();
            mWebView = null;
        }
        super.onDestroy();
    }
}
