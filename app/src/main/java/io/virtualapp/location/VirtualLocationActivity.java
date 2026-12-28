package io.virtualapp.location;

import android.Manifest;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.client.ipc.VActivityManager;
import com.lody.virtual.client.ipc.VirtualLocationManager;
import com.lody.virtual.remote.InstalledAppInfo;
import com.lody.virtual.remote.vloc.VLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.virtualapp.R;
import io.virtualapp.abs.ui.VActivity;
import io.virtualapp.abs.ui.VUiKit;
import io.virtualapp.glide.GlideUtils;

/**
 * Manages global and per-app mock (virtual) locations for apps installed inside VirtualXposed.
 */
public class VirtualLocationActivity extends VActivity {

    private static final int REQUEST_PICK_GLOBAL = 1001;
    private static final int REQUEST_PICK_APP = 1002;
    private static final int REQUEST_LOCATION_PERMISSIONS = 1003;

    private TextView mGlobalLocationView;
    private ListView mListView;
    private TextView mEmptyView;

    private final List<LocationAppItem> mItems = new ArrayList<>();
    private LocationAppAdapter mAdapter;
    private LocationAppItem mPendingPickApp;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_location_settings);

        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setTitle(R.string.menu_virtual_location);
        }

        mGlobalLocationView = findViewById(R.id.tv_global_location);
        mListView = findViewById(R.id.appdata_list);
        mEmptyView = findViewById(R.id.tv_empty_apps);

        Button editGlobalBtn = findViewById(R.id.btn_edit_global);
        Button applyAllGlobalBtn = findViewById(R.id.btn_apply_all_global);
        Button disableAllBtn = findViewById(R.id.btn_disable_all);

        mAdapter = new LocationAppAdapter();
        mListView.setAdapter(mAdapter);
        mListView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < mItems.size()) {
                showAppLocationDialog(mItems.get(position));
            }
        });

        editGlobalBtn.setOnClickListener(v -> openGlobalPicker());
        applyAllGlobalBtn.setOnClickListener(v -> enableGlobalForAllApps());
        disableAllBtn.setOnClickListener(v -> disableAllApps());

        ensureHostPermissions();
        refreshAll();
    }

    private void ensureHostPermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return;
        }
        String[] required = new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
        };
        List<String> missing = new ArrayList<>();
        for (String perm : required) {
            if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                missing.add(perm);
            }
        }
        if (!missing.isEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toArray(new String[0]), REQUEST_LOCATION_PERMISSIONS);
        }
    }

    private void refreshAll() {
        refreshGlobalSummary();
        VUiKit.defer().when(this::loadInstalledApps).done(v -> {
            mAdapter.notifyDataSetChanged();
            mEmptyView.setVisibility(mItems.isEmpty() ? View.VISIBLE : View.GONE);
        });
    }

    private void refreshGlobalSummary() {
        VLocation globalLoc = VirtualLocationManager.get().getGlobalLocation();
        if (globalLoc == null || globalLoc.isEmpty()) {
            mGlobalLocationView.setText(R.string.location_not_set);
        } else {
            String label = LocationStorage.getGlobalLabel(this);
            mGlobalLocationView.setText(formatLocation(label, globalLoc));
        }
    }

    private void loadInstalledApps() {
        List<LocationAppItem> list = new ArrayList<>();
        List<InstalledAppInfo> installedApps = VirtualCore.get().getInstalledApps(0);
        PackageManager pm = getPackageManager();
        VirtualLocationManager vlm = VirtualLocationManager.get();

        for (InstalledAppInfo appInfo : installedApps) {
            int[] users = appInfo.getInstalledUsers();
            for (int userId : users) {
                ApplicationInfo ai = appInfo.getApplicationInfo(userId);
                if (ai == null) {
                    continue;
                }
                LocationAppItem item = new LocationAppItem();
                item.userId = userId;
                item.pkgName = appInfo.packageName;
                item.path = ai.sourceDir;
                item.name = ai.loadLabel(pm);
                item.mode = vlm.getMode(userId, appInfo.packageName);
                item.location = vlm.getLocation(userId, appInfo.packageName);
                list.add(item);
            }
        }
        mItems.clear();
        mItems.addAll(list);
    }

    private void openGlobalPicker() {
        VLocation loc = VirtualLocationManager.get().getGlobalLocation();
        double lat = loc != null ? loc.latitude : 0.0;
        double lng = loc != null ? loc.longitude : 0.0;
        double alt = loc != null ? loc.altitude : 10.0;
        float acc = loc != null && loc.accuracy > 0 ? loc.accuracy : 8.0f;
        String label = LocationStorage.getGlobalLabel(this);

        LocationPickerActivity.startForResult(
                this,
                REQUEST_PICK_GLOBAL,
                getString(R.string.location_global_title),
                lat, lng, alt, acc, label
        );
    }

    private void openAppPicker(LocationAppItem item) {
        mPendingPickApp = item;
        VLocation loc = VirtualLocationManager.get().getLocation(item.userId, item.pkgName);
        if (loc == null || loc.isEmpty()) {
            loc = VirtualLocationManager.get().getGlobalLocation();
        }
        double lat = loc != null ? loc.latitude : 0.0;
        double lng = loc != null ? loc.longitude : 0.0;
        double alt = loc != null ? loc.altitude : 10.0;
        float acc = loc != null && loc.accuracy > 0 ? loc.accuracy : 8.0f;
        String label = LocationStorage.getAppLabel(this, item.userId, item.pkgName);

        LocationPickerActivity.startForResult(
                this,
                REQUEST_PICK_APP,
                item.getDisplayName(),
                lat, lng, alt, acc, label
        );
    }

    private void enableGlobalForAllApps() {
        VLocation globalLoc = VirtualLocationManager.get().getGlobalLocation();
        if (globalLoc == null || globalLoc.isEmpty()) {
            Toast.makeText(this, R.string.location_set_global_first, Toast.LENGTH_SHORT).show();
            openGlobalPicker();
            return;
        }
        VirtualLocationManager vlm = VirtualLocationManager.get();
        for (LocationAppItem item : mItems) {
            vlm.setMode(item.userId, item.pkgName, VirtualLocationManager.MODE_USE_GLOBAL);
        }
        Toast.makeText(this, R.string.location_saved_tips, Toast.LENGTH_SHORT).show();
        refreshAll();
    }

    private void disableAllApps() {
        VirtualLocationManager vlm = VirtualLocationManager.get();
        for (LocationAppItem item : mItems) {
            vlm.setMode(item.userId, item.pkgName, VirtualLocationManager.MODE_CLOSE);
        }
        Toast.makeText(this, R.string.location_disabled_all_tips, Toast.LENGTH_SHORT).show();
        refreshAll();
    }

    private void showAppLocationDialog(LocationAppItem item) {
        String[] actions = new String[]{
                getString(R.string.location_mode_close),
                getString(R.string.location_mode_global),
                getString(R.string.location_mode_self),
                getString(R.string.location_kill_app)
        };
        new AlertDialog.Builder(this)
                .setTitle(item.getDisplayName())
                .setItems(actions, (dialog, which) -> {
                    VirtualLocationManager vlm = VirtualLocationManager.get();
                    if (which == 0) {
                        vlm.setMode(item.userId, item.pkgName, VirtualLocationManager.MODE_CLOSE);
                        Toast.makeText(this, R.string.location_saved_tips, Toast.LENGTH_SHORT).show();
                        refreshAll();
                    } else if (which == 1) {
                        VLocation globalLoc = vlm.getGlobalLocation();
                        if (globalLoc == null || globalLoc.isEmpty()) {
                            Toast.makeText(this, R.string.location_set_global_first, Toast.LENGTH_SHORT).show();
                            openGlobalPicker();
                            return;
                        }
                        vlm.setMode(item.userId, item.pkgName, VirtualLocationManager.MODE_USE_GLOBAL);
                        Toast.makeText(this, R.string.location_saved_tips, Toast.LENGTH_SHORT).show();
                        refreshAll();
                    } else if (which == 2) {
                        openAppPicker(item);
                    } else if (which == 3) {
                        VActivityManager.get().killAppByPkg(item.pkgName, item.userId);
                        Toast.makeText(this, R.string.location_app_killed, Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) {
            return;
        }
        VLocation loc = new VLocation();
        loc.latitude = data.getDoubleExtra(LocationPickerActivity.EXTRA_LATITUDE, 0.0);
        loc.longitude = data.getDoubleExtra(LocationPickerActivity.EXTRA_LONGITUDE, 0.0);
        loc.altitude = data.getDoubleExtra(LocationPickerActivity.EXTRA_ALTITUDE, 10.0);
        loc.accuracy = data.getFloatExtra(LocationPickerActivity.EXTRA_ACCURACY, 8.0f);
        String label = data.getStringExtra(LocationPickerActivity.EXTRA_LABEL);

        VirtualLocationManager vlm = VirtualLocationManager.get();
        if (requestCode == REQUEST_PICK_GLOBAL) {
            vlm.setGlobalLocation(loc);
            LocationStorage.setGlobalLabel(this, label);
            Toast.makeText(this, R.string.location_saved_tips, Toast.LENGTH_SHORT).show();
            refreshAll();
        } else if (requestCode == REQUEST_PICK_APP && mPendingPickApp != null) {
            vlm.setMode(mPendingPickApp.userId, mPendingPickApp.pkgName, VirtualLocationManager.MODE_USE_SELF);
            vlm.setLocation(mPendingPickApp.userId, mPendingPickApp.pkgName, loc);
            LocationStorage.setAppLabel(this, mPendingPickApp.userId, mPendingPickApp.pkgName, label);
            VActivityManager.get().killAppByPkg(mPendingPickApp.pkgName, mPendingPickApp.userId);
            mPendingPickApp = null;
            Toast.makeText(this, R.string.location_saved_and_killed, Toast.LENGTH_SHORT).show();
            refreshAll();
        }
    }

    private String formatLocation(String label, VLocation loc) {
        if (loc == null || loc.isEmpty()) {
            return getString(R.string.location_not_set);
        }
        String coords = String.format(Locale.US, "WGS-84: %.6f, %.6f", loc.latitude, loc.longitude);
        if (!TextUtils.isEmpty(label)) {
            return label + "\n" + coords;
        }
        return coords;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private static class LocationAppItem {
        CharSequence name;
        String pkgName;
        String path;
        int userId;
        int mode;
        VLocation location;

        String getDisplayName() {
            if (userId == 0) {
                return name == null ? pkgName : name.toString();
            }
            return (name == null ? pkgName : name.toString()) + " [" + (userId + 1) + "]";
        }
    }

    private class LocationAppAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return mItems.size();
        }

        @Override
        public LocationAppItem getItem(int position) {
            return mItems.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder holder;
            if (convertView == null) {
                convertView = LayoutInflater.from(VirtualLocationActivity.this)
                        .inflate(R.layout.item_location_app, parent, false);
                holder = new ViewHolder(convertView);
                convertView.setTag(holder);
            } else {
                holder = (ViewHolder) convertView.getTag();
            }

            LocationAppItem item = getItem(position);
            holder.nameView.setText(item.getDisplayName());

            if (VirtualCore.get().isOutsideInstalled(item.pkgName)) {
                GlideUtils.loadInstalledPackageIcon(getContext(), item.pkgName, holder.iconView, android.R.drawable.sym_def_app_icon);
            } else {
                GlideUtils.loadPackageIconFromApkFile(getContext(), item.path, holder.iconView, android.R.drawable.sym_def_app_icon);
            }

            if (item.mode == VirtualLocationManager.MODE_USE_GLOBAL) {
                String label = LocationStorage.getGlobalLabel(VirtualLocationActivity.this);
                holder.locView.setText(formatLocation(label, item.location));
                holder.badgeView.setText(R.string.location_badge_global);
                holder.badgeView.setTextColor(Color.parseColor("#1976D2"));
                holder.badgeView.setBackgroundColor(Color.parseColor("#E3F2FD"));
            } else if (item.mode == VirtualLocationManager.MODE_USE_SELF) {
                String label = LocationStorage.getAppLabel(VirtualLocationActivity.this, item.userId, item.pkgName);
                holder.locView.setText(formatLocation(label, item.location));
                holder.badgeView.setText(R.string.location_badge_self);
                holder.badgeView.setTextColor(Color.parseColor("#2E7D32"));
                holder.badgeView.setBackgroundColor(Color.parseColor("#E8F5E9"));
            } else {
                holder.locView.setText(R.string.location_real_gps);
                holder.badgeView.setText(R.string.location_badge_off);
                holder.badgeView.setTextColor(Color.parseColor("#757575"));
                holder.badgeView.setBackgroundColor(Color.parseColor("#EEEEEE"));
            }

            return convertView;
        }
    }

    private static class ViewHolder {
        final ImageView iconView;
        final TextView nameView;
        final TextView locView;
        final TextView badgeView;

        ViewHolder(View root) {
            iconView = root.findViewById(R.id.item_app_icon);
            nameView = root.findViewById(R.id.item_app_name);
            locView = root.findViewById(R.id.item_location);
            badgeView = root.findViewById(R.id.item_mode_badge);
        }
    }
}
