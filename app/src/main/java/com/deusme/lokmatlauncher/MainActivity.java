package com.deusme.lokmatlauncher;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.view.DragEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

// Dashboard, sensor readings, and the persisted app-drawer layout for the Lokmat watch.
public class MainActivity extends Activity implements SensorEventListener {
    private static final int REQUEST_SENSORS = 41;
    private static final String VENDOR_HEART_RATE_SETTING = "watcherLastHart";
    private static final int LOW_BATTERY_THRESHOLD = 15;
    private static final int MAX_HOME_SHORTCUTS = 7;
    private static final String HOME_PREFS = "home_shortcuts";
    private static final String HOME_PACKAGES_KEY = "packages";
    private static final String STEP_STATE_PREFS = "daily_step_state";
    private static final String STEP_DATE_PREF = "date";
    private static final String STEP_COUNT_PREF = "count";
    private static final String STEP_COUNTER_PREF = "counter";
    private static final String DRAWER_PREFS = "app_drawer";
    private static final String DRAWER_LAYOUT_PREF = "layout";
    private static final String DRAWER_SORT_PREF = "alphabetical";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SensorManager sensorManager;
    private Sensor stepSensor;
    private Sensor stepDetectorSensor;
    private Sensor heartSensor;
    private DashboardView dashboard;
    private final ArrayList<String> pinnedPackages = new ArrayList<>();
    private final Map<String, Drawable> shortcutIconCache = new HashMap<>();
    private final ArrayList<AppFolder> appFolders = new ArrayList<>();
    private final ArrayList<String> appDrawerOrder = new ArrayList<>();
    private boolean appDrawerAlphabetical = true;
    private boolean removalMode;
    private String pendingRemovalPackage;
    private int steps = -1;
    private int heartRate = -1;
    private int batteryPercent = 100;
    private boolean batteryPluggedIn;
    private boolean batteryCharging;
    private boolean vendorHeartRateAvailable;
    private float lastCounterRaw = Float.NaN;
    private String stepDateKey = "";
    private boolean stepCounterRegistered;
    private boolean batteryReceiverRegistered;

    private static final class AppFolder {
        final String id;
        String name;
        final ArrayList<String> packages = new ArrayList<>();

        AppFolder(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    private static final class DrawerEntry {
        final String id;
        final String packageName;
        final AppFolder folder;

        private DrawerEntry(String id, String packageName, AppFolder folder) {
            this.id = id;
            this.packageName = packageName;
            this.folder = folder;
        }

        static DrawerEntry app(String packageName) {
            return new DrawerEntry("app:" + packageName, packageName, null);
        }

        static DrawerEntry folder(AppFolder folder) {
            return new DrawerEntry("folder:" + folder.id, null, folder);
        }

        boolean isFolder() {
            return folder != null;
        }
    }

    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            refreshStepCount();
            refreshHeartRate();
            if (dashboard != null) dashboard.invalidate();
            handler.postDelayed(this, 1000L);
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level >= 0 && scale > 0) {
                batteryPercent = Math.max(0, Math.min(100, Math.round(level * 100f / scale)));
            }
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
            int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            batteryPluggedIn = plugged != 0;
            batteryCharging = status == BatteryManager.BATTERY_STATUS_CHARGING;
            if (dashboard != null) dashboard.invalidate();
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applyImmersiveMode();

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        loadPinnedPackages();
        loadAppDrawerLayout();
        loadStepState();

        dashboard = new DashboardView(this);
        setContentView(dashboard);
        readBatteryOnce();
        refreshStepCount();
        refreshHeartRate();
        requestSensorPermissionsIfNeeded();
    }

    private void applyImmersiveMode() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersiveMode();
    }

    @Override protected void onResume() {
        super.onResume();
        handler.removeCallbacks(clockTick);
        handler.post(clockTick);
        if (!batteryReceiverRegistered) {
            registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            batteryReceiverRegistered = true;
        }
        readBatteryOnce();
        refreshStepCount();
        refreshHeartRate();
        registerAvailableSensors();
    }

    @Override protected void onPause() {
        super.onPause();
        handler.removeCallbacks(clockTick);
        // Keep step tracking alive while the display sleeps or another app is open.
        // Heart-rate sampling is only needed while this dashboard is visible.
        if (sensorManager != null && heartSensor != null) sensorManager.unregisterListener(this, heartSensor);
        if (batteryReceiverRegistered) {
            unregisterReceiver(batteryReceiver);
            batteryReceiverRegistered = false;
        }
    }

    @Override protected void onDestroy() {
        if (sensorManager != null) sensorManager.unregisterListener(this);
        super.onDestroy();
    }

    private void readBatteryOnce() {
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery != null) batteryReceiver.onReceive(this, battery);
    }

    private void refreshStepCount() {
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        if (!today.equals(stepDateKey)) {
            stepDateKey = today;
            steps = 0;
            persistStepState();
        }
    }

    private void loadStepState() {
        SharedPreferences state = getSharedPreferences(STEP_STATE_PREFS, MODE_PRIVATE);
        stepDateKey = state.getString(STEP_DATE_PREF, "");
        steps = state.getInt(STEP_COUNT_PREF, -1);
        lastCounterRaw = state.getFloat(STEP_COUNTER_PREF, Float.NaN);
    }

    private void persistStepState() {
        SharedPreferences.Editor editor = getSharedPreferences(STEP_STATE_PREFS, MODE_PRIVATE)
                .edit()
                .putString(STEP_DATE_PREF, stepDateKey)
                .putInt(STEP_COUNT_PREF, steps);
        if (Float.isNaN(lastCounterRaw)) {
            editor.remove(STEP_COUNTER_PREF);
        } else {
            editor.putFloat(STEP_COUNTER_PREF, lastCounterRaw);
        }
        editor.apply();
    }

    private void updateStepsFromCounter(float raw) {
        refreshStepCount();
        if (Float.isNaN(lastCounterRaw)) {
            if (steps < 0) steps = 0;
        } else if (raw >= lastCounterRaw) {
            steps = Math.max(0, steps) + Math.max(0, Math.round(raw - lastCounterRaw));
        } else {
            // The hardware counter can restart after a watch reboot; keep today's saved total.
            steps = Math.max(0, steps) + Math.max(0, Math.round(raw));
        }
        lastCounterRaw = raw;
        persistStepState();
    }

    private void addDetectedStep() {
        refreshStepCount();
        steps = Math.max(0, steps) + 1;
        persistStepState();
    }

    private void refreshHeartRate() {
        try {
            // Lokmat's heart monitor publishes its latest reading through this Settings.Secure key.
            int current = Settings.Secure.getInt(getContentResolver(), VENDOR_HEART_RATE_SETTING, -1);
            vendorHeartRateAvailable = current > 0 && current < 250;
            if (vendorHeartRateAvailable) heartRate = current;
        } catch (SecurityException ignored) {
            vendorHeartRateAvailable = false;
        }
    }

    private void requestSensorPermissionsIfNeeded() {
        ArrayList<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 29
                && checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.ACTIVITY_RECOGNITION);
        }
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.BODY_SENSORS);
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), REQUEST_SENSORS);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_SENSORS) registerAvailableSensors();
    }

    private void registerAvailableSensors() {
        if (sensorManager == null) return;
        if (Build.VERSION.SDK_INT < 29
                || checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED) {
            if (stepSensor == null) stepSensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
            if (stepDetectorSensor == null) stepDetectorSensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
            stepCounterRegistered = stepSensor != null
                    && sensorManager.registerListener(this, stepSensor, SensorManager.SENSOR_DELAY_NORMAL);
            if (!stepCounterRegistered && stepDetectorSensor != null) {
                sensorManager.registerListener(this, stepDetectorSensor, SensorManager.SENSOR_DELAY_NORMAL);
            }
        }
        if (Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED) {
            // Heart-rate sensors can be hidden until BODY_SENSORS has been granted.
            if (heartSensor == null) heartSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE);
            Log.i("LokmatSensors", "heart candidates=" + sensorManager.getSensorList(Sensor.TYPE_HEART_RATE).size()
                    + ", default=" + (heartSensor == null ? "null" : heartSensor.getName()));
            if (heartSensor != null) {
                boolean registered = sensorManager.registerListener(this, heartSensor, SensorManager.SENSOR_DELAY_NORMAL);
                Log.i("LokmatSensors", "heart listener registered=" + registered);
            }
        }
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_STEP_COUNTER && event.values.length > 0) {
            updateStepsFromCounter(event.values[0]);
        } else if (event.sensor.getType() == Sensor.TYPE_STEP_DETECTOR && !stepCounterRegistered) {
            addDetectedStep();
        } else if (event.sensor.getType() == Sensor.TYPE_HEART_RATE && event.values.length > 0) {
            int value = Math.round(event.values[0]);
            if (!vendorHeartRateAvailable && value > 0 && value < 250) heartRate = value;
            Log.i("LokmatSensors", "heart sample=" + value);
        }
        if (dashboard != null) dashboard.invalidate();
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    private void launchCamera() {
        Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        if (camera.resolveActivity(getPackageManager()) != null) {
            startActivity(camera);
            return;
        }
        Intent fallback = getPackageManager().getLaunchIntentForPackage("com.mediatek.camera");
        if (fallback != null) startActivity(fallback);
        else Toast.makeText(this, "Камера не найдена", Toast.LENGTH_SHORT).show();
    }

    private void launchWatchActivity(String activityName, String metricName) {
        Intent intent = new Intent(Intent.ACTION_MAIN)
                .setComponent(new ComponentName("com.hebs.mywatch3", activityName));
        if (intent.resolveActivity(getPackageManager()) == null) {
            Toast.makeText(this, metricName + " недоступен", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(intent);
        } catch (Exception ignored) {
            Toast.makeText(this, metricName + " недоступен", Toast.LENGTH_SHORT).show();
        }
    }

    private void launchClockApp() {
        Intent clock = getPackageManager().getLaunchIntentForPackage("com.android.deskclock");
        if (clock == null) {
            Toast.makeText(this, "Приложение часов не найдено", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(clock);
        } catch (Exception ignored) {
            Toast.makeText(this, "Не удалось открыть часы", Toast.LENGTH_SHORT).show();
        }
    }

    private void loadPinnedPackages() {
        String saved = getSharedPreferences(HOME_PREFS, MODE_PRIVATE).getString(HOME_PACKAGES_KEY, "");
        PackageManager pm = getPackageManager();
        if (saved.isEmpty()) return;
        for (String packageName : saved.split("\n")) {
            if (pinnedPackages.size() >= MAX_HOME_SHORTCUTS - 1) break;
            if (packageName.isEmpty()
                    || pinnedPackages.contains(packageName)) continue;
            if (pm.getLaunchIntentForPackage(packageName) != null) pinnedPackages.add(packageName);
        }
    }

    private void persistPinnedPackages() {
        StringBuilder saved = new StringBuilder();
        for (String packageName : pinnedPackages) {
            if (saved.length() > 0) saved.append('\n');
            saved.append(packageName);
        }
        getSharedPreferences(HOME_PREFS, MODE_PRIVATE)
                .edit()
                .putString(HOME_PACKAGES_KEY, saved.toString())
                .apply();
    }

    private boolean isPinned(String packageName) {
        return pinnedPackages.contains(packageName);
    }

    private void addPinnedPackage(String packageName) {
        if (isPinned(packageName)) {
            Toast.makeText(this, "Это приложение уже закреплено", Toast.LENGTH_SHORT).show();
            return;
        }
        if (pinnedPackages.size() + 1 >= MAX_HOME_SHORTCUTS) {
            Toast.makeText(this, "Максимум 7 ярлыков, включая камеру", Toast.LENGTH_SHORT).show();
            return;
        }
        pinnedPackages.add(packageName);
        shortcutIconCache.remove(packageName);
        persistPinnedPackages();
        if (dashboard != null) dashboard.invalidate();
        Toast.makeText(this, "Приложение добавлено", Toast.LENGTH_SHORT).show();
    }

    private String appLabel(String packageName) {
        try {
            CharSequence label = getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(packageName, 0));
            return label == null ? packageName : label.toString();
        } catch (PackageManager.NameNotFoundException ignored) {
            return packageName;
        }
    }

    private void loadAppDrawerLayout() {
        SharedPreferences prefs = getSharedPreferences(DRAWER_PREFS, MODE_PRIVATE);
        appDrawerAlphabetical = prefs.getBoolean(DRAWER_SORT_PREF, true);
        String saved = prefs.getString(DRAWER_LAYOUT_PREF, "");
        if (saved.isEmpty()) return;

        try {
            JSONObject layout = new JSONObject(saved);
            JSONArray order = layout.optJSONArray("order");
            if (order != null) {
                for (int i = 0; i < order.length(); i++) {
                    String id = order.optString(i, "");
                    if (!id.isEmpty() && !appDrawerOrder.contains(id)) appDrawerOrder.add(id);
                }
            }
            JSONArray folders = layout.optJSONArray("folders");
            if (folders == null) return;
            for (int i = 0; i < folders.length(); i++) {
                JSONObject savedFolder = folders.optJSONObject(i);
                if (savedFolder == null) continue;
                String id = savedFolder.optString("id", "");
                String name = savedFolder.optString("name", "").trim();
                if (id.isEmpty()) continue;
                AppFolder folder = new AppFolder(id, name.isEmpty() ? "Папка" : name);
                JSONArray packages = savedFolder.optJSONArray("packages");
                if (packages != null) {
                    for (int j = 0; j < packages.length(); j++) {
                        String packageName = packages.optString(j, "");
                        if (!packageName.isEmpty() && !folder.packages.contains(packageName)) {
                            folder.packages.add(packageName);
                        }
                    }
                }
                appFolders.add(folder);
            }
        } catch (JSONException ignored) {
            appFolders.clear();
            appDrawerOrder.clear();
        }
    }

    private void persistAppDrawerLayout() {
        try {
            JSONObject layout = new JSONObject();
            JSONArray order = new JSONArray();
            for (String id : appDrawerOrder) order.put(id);
            layout.put("order", order);

            JSONArray folders = new JSONArray();
            for (AppFolder folder : appFolders) {
                JSONObject item = new JSONObject();
                item.put("id", folder.id);
                item.put("name", folder.name);
                JSONArray packages = new JSONArray();
                for (String packageName : folder.packages) packages.put(packageName);
                item.put("packages", packages);
                folders.put(item);
            }
            layout.put("folders", folders);
            getSharedPreferences(DRAWER_PREFS, MODE_PRIVATE).edit()
                    .putBoolean(DRAWER_SORT_PREF, appDrawerAlphabetical)
                    .putString(DRAWER_LAYOUT_PREF, layout.toString())
                    .apply();
        } catch (JSONException ignored) {
            Toast.makeText(this, "Не удалось сохранить порядок приложений", Toast.LENGTH_SHORT).show();
        }
    }

    private AppFolder findFolder(String folderId) {
        for (AppFolder folder : appFolders) {
            if (folder.id.equals(folderId)) return folder;
        }
        return null;
    }

    private AppFolder findPackageFolder(String packageName) {
        for (AppFolder folder : appFolders) {
            if (folder.packages.contains(packageName)) return folder;
        }
        return null;
    }

    private void removeFromPackageFolder(String packageName) {
        for (int i = appFolders.size() - 1; i >= 0; i--) {
            AppFolder folder = appFolders.get(i);
            folder.packages.remove(packageName);
            if (folder.packages.size() < 2) {
                appFolders.remove(i);
                appDrawerOrder.remove("folder:" + folder.id);
                if (!folder.packages.isEmpty()) {
                    String remaining = folder.packages.get(0);
                    String rootId = "app:" + remaining;
                    if (!appDrawerOrder.contains(rootId)) appDrawerOrder.add(rootId);
                }
            }
        }
    }

    private void normalizeDrawerLayout(Set<String> installedPackages) {
        Set<String> seen = new HashSet<>();
        for (int i = appFolders.size() - 1; i >= 0; i--) {
            AppFolder folder = appFolders.get(i);
            for (int j = folder.packages.size() - 1; j >= 0; j--) {
                String packageName = folder.packages.get(j);
                if (!installedPackages.contains(packageName) || !seen.add(packageName)) {
                    folder.packages.remove(j);
                }
            }
            if (folder.packages.size() < 2) {
                appFolders.remove(i);
                appDrawerOrder.remove("folder:" + folder.id);
                if (!folder.packages.isEmpty()) {
                    String packageName = folder.packages.get(0);
                    seen.remove(packageName);
                    String id = "app:" + packageName;
                    if (!appDrawerOrder.contains(id)) appDrawerOrder.add(id);
                }
            }
        }
        seen.clear();
        for (AppFolder folder : appFolders) seen.addAll(folder.packages);
        appDrawerOrder.removeIf(id -> {
            if (id.startsWith("app:")) return !installedPackages.contains(id.substring(4)) || seen.contains(id.substring(4));
            if (id.startsWith("folder:")) return findFolder(id.substring(7)) == null;
            return true;
        });
        ArrayList<String> newPackages = new ArrayList<>();
        for (String packageName : installedPackages) {
            if (!seen.contains(packageName) && !appDrawerOrder.contains("app:" + packageName)) {
                newPackages.add(packageName);
            }
        }
        newPackages.sort((left, right) -> String.CASE_INSENSITIVE_ORDER.compare(appLabel(left), appLabel(right)));
        for (String packageName : newPackages) appDrawerOrder.add("app:" + packageName);
        for (AppFolder folder : appFolders) {
            String id = "folder:" + folder.id;
            if (!appDrawerOrder.contains(id)) appDrawerOrder.add(id);
        }
    }

    private ArrayList<DrawerEntry> buildDrawerEntries(
            Map<String, ResolveInfo> appsByPackage, String folderId) {
        ArrayList<DrawerEntry> entries = new ArrayList<>();
        if (folderId != null) {
            AppFolder folder = findFolder(folderId);
            if (folder != null) {
                for (String packageName : folder.packages) {
                    if (appsByPackage.containsKey(packageName)) entries.add(DrawerEntry.app(packageName));
                }
            }
        } else {
            Set<String> inFolders = new HashSet<>();
            for (AppFolder folder : appFolders) inFolders.addAll(folder.packages);
            for (String id : appDrawerOrder) {
                if (id.startsWith("app:")) {
                    String packageName = id.substring(4);
                    if (appsByPackage.containsKey(packageName) && !inFolders.contains(packageName)) {
                        entries.add(DrawerEntry.app(packageName));
                    }
                } else if (id.startsWith("folder:")) {
                    AppFolder folder = findFolder(id.substring(7));
                    if (folder != null && !folder.packages.isEmpty()) entries.add(DrawerEntry.folder(folder));
                }
            }
        }
        if (appDrawerAlphabetical) {
            PackageManager pm = getPackageManager();
            entries.sort((left, right) -> String.CASE_INSENSITIVE_ORDER.compare(
                    drawerEntryLabel(left, pm), drawerEntryLabel(right, pm)));
        }
        return entries;
    }

    private String drawerEntryLabel(DrawerEntry entry, PackageManager pm) {
        if (entry.isFolder()) return entry.folder.name;
        try {
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(entry.packageName, 0));
            return label == null ? entry.packageName : label.toString();
        } catch (PackageManager.NameNotFoundException ignored) {
            return entry.packageName;
        }
    }

    private void toggleRemovalMode() {
        if (pinnedPackages.isEmpty() && !removalMode) {
            Toast.makeText(this, "Нет добавленных приложений", Toast.LENGTH_SHORT).show();
            return;
        }
        removalMode = !removalMode;
        pendingRemovalPackage = null;
        if (dashboard != null) dashboard.invalidate();
        Toast.makeText(this,
                removalMode
                        ? "Выберите приложение; нажмите его ещё раз для удаления"
                        : "Режим удаления отменён",
                Toast.LENGTH_LONG).show();
    }

    private void handleShortcutTap(int index) {
        if (index == 0) {
            if (removalMode) {
                Toast.makeText(this, "Камеру нельзя убрать с панели", Toast.LENGTH_SHORT).show();
            } else {
                launchCamera();
            }
            return;
        }

        int pinnedIndex = index - 1;
        if (pinnedIndex < 0 || pinnedIndex >= pinnedPackages.size()) return;
        String packageName = pinnedPackages.get(pinnedIndex);
        if (removalMode) {
            if (packageName.equals(pendingRemovalPackage)) {
                pinnedPackages.remove(packageName);
                shortcutIconCache.remove(packageName);
                pendingRemovalPackage = null;
                persistPinnedPackages();
                if (pinnedPackages.isEmpty()) removalMode = false;
                if (dashboard != null) dashboard.invalidate();
                Toast.makeText(this, "Удалено: " + appLabel(packageName), Toast.LENGTH_SHORT).show();
            } else {
                pendingRemovalPackage = packageName;
                if (dashboard != null) dashboard.invalidate();
                Toast.makeText(this, "Нажмите ещё раз для удаления: " + appLabel(packageName),
                        Toast.LENGTH_LONG).show();
            }
            return;
        }

        Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
        if (launch == null) {
            Toast.makeText(this, "Приложение недоступно", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(launch);
        } catch (Exception ignored) {
            Toast.makeText(this, "Не удалось открыть приложение", Toast.LENGTH_SHORT).show();
        }
    }

    private void showAppDrawer() {
        showAppDrawer(false);
    }

    private void showDrawerEntryActions(DrawerEntry entry, Dialog appDrawer, ResolveInfo appInfo, boolean allowMove) {
        PackageManager pm = getPackageManager();
        if (entry.isFolder()) {
            AppFolder folder = entry.folder;
            new AlertDialog.Builder(this)
                    .setTitle(folder.name)
                    .setItems(new String[] {"Переименовать", "Переместить", "Расформировать папку"}, (menu, action) -> {
                        if (action == 0) {
                            renameFolder(folder, () -> {
                                handler.post(() -> {
                                    appDrawer.dismiss();
                                    showAppDrawer(false);
                                });
                            });
                        } else if (action == 1) {
                            beginDrawerMove(entry.id);
                        } else if (action == 2) {
                            dissolveFolder(folder);
                            handler.post(() -> {
                                appDrawer.dismiss();
                                showAppDrawer(false);
                            });
                        }
                    })
                    .setNegativeButton("Отмена", null)
                    .show();
            return;
        }

        String packageName = entry.packageName;
        String appName = drawerEntryLabel(entry, pm);
        String[] actions = allowMove
                ? new String[] {"Открыть", "Сведения о приложении", "Удалить с устройства", "Переместить"}
                : new String[] {"Открыть", "Сведения о приложении", "Удалить с устройства"};
        new AlertDialog.Builder(this)
                .setTitle(appName)
                .setItems(actions, (menu, action) -> {
                    if (allowMove && action == 3) {
                        beginDrawerMove(entry.id);
                        return;
                    }
                    Intent intent;
                    if (action == 0) {
                        intent = pm.getLaunchIntentForPackage(packageName);
                        if (intent == null && appInfo != null) {
                            intent = new Intent(Intent.ACTION_MAIN)
                                    .addCategory(Intent.CATEGORY_LAUNCHER)
                                    .setComponent(new ComponentName(packageName, appInfo.activityInfo.name));
                        }
                    } else if (action == 1) {
                        intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", packageName, null));
                    } else {
                        intent = new Intent(Intent.ACTION_DELETE,
                                Uri.fromParts("package", packageName, null));
                    }
                    appDrawer.dismiss();
                    try {
                        startActivity(intent);
                    } catch (Exception ignored) {
                        Toast.makeText(this, "Не удалось выполнить действие", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void beginDrawerMove(String entryId) {
        pendingDrawerMoveId = entryId;
        Toast.makeText(this, "Зажмите элемент: в центр приложения — папка, к краю — сортировка",
                Toast.LENGTH_LONG).show();
    }

    private String pendingDrawerMoveId;

    private void renameFolder(AppFolder folder, Runnable afterSave) {
        EditText nameInput = new EditText(this);
        nameInput.setSingleLine(true);
        nameInput.setText(folder.name);
        nameInput.setSelection(nameInput.length());
        new AlertDialog.Builder(this)
                .setTitle("Название папки")
                .setView(nameInput)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    String name = nameInput.getText().toString().trim();
                    if (!name.isEmpty()) {
                        folder.name = name;
                        persistAppDrawerLayout();
                    }
                    afterSave.run();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void dissolveFolder(AppFolder folder) {
        appFolders.remove(folder);
        appDrawerOrder.remove("folder:" + folder.id);
        for (String packageName : folder.packages) {
            String id = "app:" + packageName;
            if (!appDrawerOrder.contains(id)) appDrawerOrder.add(id);
        }
        persistAppDrawerLayout();
    }

    private void showAppDrawer(boolean addShortcutMode) {
        if (addShortcutMode && pinnedPackages.size() + 1 >= MAX_HOME_SHORTCUTS) {
            Toast.makeText(this, "На экране уже 7 ярлыков", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent query = new Intent(Intent.ACTION_MAIN, null);
        query.addCategory(Intent.CATEGORY_LAUNCHER);
        PackageManager pm = getPackageManager();
        List<ResolveInfo> resolved = pm.queryIntentActivities(query, 0);
        Map<String, ResolveInfo> appsByPackage = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ResolveInfo info : resolved) {
            String packageName = info.activityInfo.packageName;
            if (addShortcutMode && getPackageName().equals(packageName)) continue;
            if (addShortcutMode && pinnedPackages.contains(packageName)) continue;
            appsByPackage.putIfAbsent(packageName, info);
        }
        if (appsByPackage.isEmpty()) return;
        if (!addShortcutMode) {
            normalizeDrawerLayout(appsByPackage.keySet());
            persistAppDrawerLayout();
        }

        Dialog dialog = new Dialog(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(Color.BLACK);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(10), 0, dp(8), 0);
        TextView title = new TextView(this);
        title.setText(addShortcutMode ? "ДОБАВИТЬ НА ЭКРАН" : "ПРИЛОЖЕНИЯ");
        title.setTextColor(Color.rgb(145, 155, 165));
        title.setTextSize(12);
        title.setLetterSpacing(0.12f);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

        TextView sortOrBack = new TextView(this);
        sortOrBack.setTextColor(Color.WHITE);
        sortOrBack.setTextSize(11);
        sortOrBack.setGravity(Gravity.CENTER);
        header.addView(sortOrBack, new LinearLayout.LayoutParams(dp(92), ViewGroup.LayoutParams.MATCH_PARENT));

        TextView close = new TextView(this);
        close.setText("\u00D7");
        close.setTextColor(Color.WHITE);
        close.setTextSize(28);
        close.setGravity(Gravity.CENTER);
        header.addView(close, new LinearLayout.LayoutParams(dp(38), ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));

        GridView grid = new GridView(this);
        grid.setNumColumns(4);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(dp(4));
        grid.setVerticalSpacing(dp(8));
        grid.setPadding(dp(10), dp(6), dp(10), dp(10));
        grid.setSelector(android.R.color.transparent);
        grid.setBackgroundColor(Color.BLACK);

        String[] currentFolderId = {null};
        ArrayList<DrawerEntry> entries = new ArrayList<>();
        Runnable[] refreshHolder = {null};
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return entries.size(); }
            @Override public Object getItem(int position) { return entries.get(position); }
            @Override public long getItemId(int position) { return position; }

            @Override public View getView(int position, View recycled, ViewGroup parent) {
                DrawerEntry entry = entries.get(position);
                LinearLayout cell = new LinearLayout(MainActivity.this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                cell.setPadding(dp(3), dp(6), dp(3), dp(4));
                cell.setBackgroundColor(entry.id.equals(pendingDrawerMoveId)
                        ? Color.rgb(28, 54, 72) : Color.TRANSPARENT);

                if (entry.isFolder()) {
                    TextView folderIcon = new TextView(MainActivity.this);
                    folderIcon.setText("📁");
                    folderIcon.setTextColor(Color.rgb(160, 205, 230));
                    folderIcon.setTextSize(34);
                    folderIcon.setGravity(Gravity.CENTER);
                    cell.addView(folderIcon, new LinearLayout.LayoutParams(dp(46), dp(46)));
                } else {
                    ResolveInfo info = appsByPackage.get(entry.packageName);
                    ImageView icon = new ImageView(MainActivity.this);
                    if (info != null) icon.setImageDrawable(info.loadIcon(pm));
                    icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    cell.addView(icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
                }

                TextView label = new TextView(MainActivity.this);
                String text = drawerEntryLabel(entry, pm);
                if (entry.isFolder()) text += " (" + entry.folder.packages.size() + ")";
                label.setText(text);
                label.setTextColor(Color.WHITE);
                label.setTextSize(10);
                label.setGravity(Gravity.CENTER);
                label.setMaxLines(2);
                cell.addView(label, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(30)));
                cell.setOnDragListener((targetView, event) -> {
                    if (event.getAction() == DragEvent.ACTION_DRAG_STARTED) {
                        return event.getLocalState() instanceof String;
                    }
                    if (event.getAction() == DragEvent.ACTION_DROP) {
                        float yFraction = event.getY() / Math.max(1f, targetView.getHeight());
                        boolean centerDrop = yFraction >= 0.3f && yFraction <= 0.7f;
                        handleDrawerDrop(String.valueOf(event.getLocalState()), entry,
                                currentFolderId[0], centerDrop, yFraction > 0.5f);
                        if (refreshHolder[0] != null) refreshHolder[0].run();
                        return true;
                    }
                    return event.getAction() == DragEvent.ACTION_DRAG_LOCATION
                            || event.getAction() == DragEvent.ACTION_DRAG_ENTERED
                            || event.getAction() == DragEvent.ACTION_DRAG_EXITED
                            || event.getAction() == DragEvent.ACTION_DRAG_ENDED;
                });
                return cell;
            }
        };
        grid.setAdapter(adapter);

        Runnable refresh = () -> {
            if (currentFolderId[0] != null) {
                AppFolder folder = findFolder(currentFolderId[0]);
                if (folder == null) currentFolderId[0] = null;
                else title.setText(folder.name.toUpperCase(Locale.getDefault()));
            }
            if (currentFolderId[0] == null) title.setText("ПРИЛОЖЕНИЯ");
            sortOrBack.setText(addShortcutMode ? ""
                    : currentFolderId[0] == null
                            ? (appDrawerAlphabetical ? "СОРТ: А–Я" : "СОРТ: ВРУЧН.")
                            : "← НАЗАД");
            entries.clear();
            entries.addAll(addShortcutMode
                    ? buildShortcutEntries(appsByPackage)
                    : buildDrawerEntries(appsByPackage, currentFolderId[0]));
            adapter.notifyDataSetChanged();
        };
        refreshHolder[0] = refresh;
        refresh.run();

        close.setOnClickListener(v -> {
            pendingDrawerMoveId = null;
            dialog.dismiss();
        });
        sortOrBack.setOnClickListener(v -> {
            if (currentFolderId[0] != null) {
                currentFolderId[0] = null;
            } else if (!addShortcutMode) {
                appDrawerAlphabetical = !appDrawerAlphabetical;
                persistAppDrawerLayout();
                Toast.makeText(this, appDrawerAlphabetical ? "Сортировка: А–Я" : "Сортировка: вручную",
                        Toast.LENGTH_SHORT).show();
            }
            refresh.run();
        });
        header.setOnDragListener((view, event) -> {
            if (event.getAction() == DragEvent.ACTION_DRAG_STARTED) return event.getLocalState() instanceof String;
            if (event.getAction() == DragEvent.ACTION_DROP && currentFolderId[0] != null) {
                String sourceId = String.valueOf(event.getLocalState());
                if (sourceId.startsWith("app:")) {
                    movePackageToRoot(sourceId.substring(4));
                    currentFolderId[0] = null;
                    refresh.run();
                    return true;
                }
            }
            return event.getAction() == DragEvent.ACTION_DRAG_LOCATION
                    || event.getAction() == DragEvent.ACTION_DRAG_ENTERED
                    || event.getAction() == DragEvent.ACTION_DRAG_EXITED
                    || event.getAction() == DragEvent.ACTION_DRAG_ENDED;
        });
        grid.setOnItemClickListener((parent, view, position, id) -> {
            DrawerEntry target = entries.get(position);
            if (addShortcutMode) {
                if (!target.isFolder()) {
                    addPinnedPackage(target.packageName);
                    dialog.dismiss();
                }
            } else if (target.isFolder()) {
                currentFolderId[0] = target.folder.id;
                pendingDrawerMoveId = null;
                refresh.run();
            } else {
                launchDrawerApp(target.packageName, appsByPackage.get(target.packageName), dialog);
            }
        });
        grid.setOnItemLongClickListener((parent, view, position, id) -> {
            DrawerEntry target = entries.get(position);
            if (target.id.equals(pendingDrawerMoveId)) {
                ClipData data = ClipData.newPlainText("drawer-entry", target.id);
                pendingDrawerMoveId = null;
                view.startDragAndDrop(data, new View.DragShadowBuilder(view), target.id, 0);
                adapter.notifyDataSetChanged();
                return true;
            }
            showDrawerEntryActions(target, dialog,
                    target.isFolder() ? null : appsByPackage.get(target.packageName), !addShortcutMode);
            return true;
        });
        grid.setOnDragListener((view, event) -> {
            if (event.getAction() == DragEvent.ACTION_DRAG_STARTED) return event.getLocalState() instanceof String;
            if (event.getAction() == DragEvent.ACTION_DROP) {
                int position = grid.pointToPosition(Math.round(event.getX()), Math.round(event.getY()));
                String sourceId = String.valueOf(event.getLocalState());
                if (position >= 0 && position < entries.size()) {
                    View targetView = grid.getChildAt(position - grid.getFirstVisiblePosition());
                    float yFraction = targetView == null ? 0.5f
                            : (event.getY() - targetView.getTop()) / Math.max(1f, targetView.getHeight());
                    boolean centerDrop = yFraction >= 0.3f && yFraction <= 0.7f;
                    handleDrawerDrop(sourceId, entries.get(position), currentFolderId[0],
                            centerDrop, yFraction > 0.5f);
                } else if (currentFolderId[0] != null && sourceId.startsWith("app:")) {
                    movePackageToRoot(sourceId.substring(4));
                    currentFolderId[0] = null;
                } else if (currentFolderId[0] == null) {
                    moveRootEntryToEnd(sourceId);
                }
                refresh.run();
                return true;
            }
            return event.getAction() == DragEvent.ACTION_DRAG_LOCATION
                    || event.getAction() == DragEvent.ACTION_DRAG_ENTERED
                    || event.getAction() == DragEvent.ACTION_DRAG_EXITED
                    || event.getAction() == DragEvent.ACTION_DRAG_ENDED;
        });
        content.addView(grid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        dialog.setContentView(content);
        dialog.setCancelable(true);
        dialog.setOnDismissListener(ignored -> pendingDrawerMoveId = null);
        dialog.setOnShowListener(ignored -> {
            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
                dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                dialog.getWindow().getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    private ArrayList<DrawerEntry> buildShortcutEntries(Map<String, ResolveInfo> appsByPackage) {
        ArrayList<DrawerEntry> entries = new ArrayList<>();
        for (String packageName : appsByPackage.keySet()) {
            if (!getPackageName().equals(packageName) && !pinnedPackages.contains(packageName)) {
                entries.add(DrawerEntry.app(packageName));
            }
        }
        PackageManager pm = getPackageManager();
        entries.sort((left, right) -> String.CASE_INSENSITIVE_ORDER.compare(
                drawerEntryLabel(left, pm), drawerEntryLabel(right, pm)));
        return entries;
    }

    private void launchDrawerApp(String packageName, ResolveInfo info, Dialog drawer) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
        if (launch == null && info != null) {
            launch = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(new ComponentName(packageName, info.activityInfo.name));
        }
        if (launch == null) {
            Toast.makeText(this, "Приложение недоступно", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(launch);
            drawer.dismiss();
        } catch (Exception ignored) {
            Toast.makeText(this, "Не удалось открыть приложение", Toast.LENGTH_SHORT).show();
        }
    }

    private void movePackageToRoot(String packageName) {
        removeFromPackageFolder(packageName);
        String id = "app:" + packageName;
        appDrawerOrder.remove(id);
        appDrawerOrder.add(id);
        appDrawerAlphabetical = false;
        persistAppDrawerLayout();
    }

    private void moveRootEntryToEnd(String entryId) {
        if (!entryId.startsWith("app:") && !entryId.startsWith("folder:")) return;
        if (!appDrawerOrder.remove(entryId)) return;
        appDrawerOrder.add(entryId);
        appDrawerAlphabetical = false;
        persistAppDrawerLayout();
    }

    private void moveRootEntryBefore(String sourceId, String targetId) {
        if (sourceId.equals(targetId)) return;
        appDrawerOrder.remove(sourceId);
        int targetIndex = appDrawerOrder.indexOf(targetId);
        if (targetIndex < 0) appDrawerOrder.add(sourceId);
        else appDrawerOrder.add(targetIndex, sourceId);
        appDrawerAlphabetical = false;
        persistAppDrawerLayout();
    }

    private void moveRootEntryAfter(String sourceId, String targetId) {
        if (sourceId.equals(targetId)) return;
        appDrawerOrder.remove(sourceId);
        int targetIndex = appDrawerOrder.indexOf(targetId);
        if (targetIndex < 0) appDrawerOrder.add(sourceId);
        else appDrawerOrder.add(targetIndex + 1, sourceId);
        appDrawerAlphabetical = false;
        persistAppDrawerLayout();
    }

    private void createFolderFromApps(String firstPackage, String secondPackage) {
        int firstIndex = appDrawerOrder.indexOf("app:" + firstPackage);
        int secondIndex = appDrawerOrder.indexOf("app:" + secondPackage);
        removeFromPackageFolder(firstPackage);
        removeFromPackageFolder(secondPackage);

        appDrawerOrder.remove("app:" + firstPackage);
        appDrawerOrder.remove("app:" + secondPackage);
        AppFolder folder = new AppFolder(UUID.randomUUID().toString(), "Новая папка");
        folder.packages.add(firstPackage);
        folder.packages.add(secondPackage);
        appFolders.add(folder);
        int insertAt = Math.max(0, Math.min(firstIndex < 0 ? secondIndex : firstIndex, appDrawerOrder.size()));
        appDrawerOrder.add(insertAt, "folder:" + folder.id);
        appDrawerAlphabetical = false;
        persistAppDrawerLayout();
    }

    private void handleDrawerDrop(
            String sourceId, DrawerEntry target, String currentFolderId,
            boolean centerDrop, boolean insertAfter) {
        if (sourceId == null || target == null || sourceId.equals(target.id)) return;
        boolean sourceIsFolder = sourceId.startsWith("folder:");
        boolean sourceIsApp = sourceId.startsWith("app:");
        if (!sourceIsFolder && !sourceIsApp) return;

        if (sourceIsFolder) {
            AppFolder sourceFolder = findFolder(sourceId.substring(7));
            if (sourceFolder == null) return;
            if (target.isFolder()) {
                AppFolder targetFolder = target.folder;
                if (sourceFolder == targetFolder) return;
                for (String packageName : sourceFolder.packages) {
                    if (!targetFolder.packages.contains(packageName)) targetFolder.packages.add(packageName);
                }
                appFolders.remove(sourceFolder);
                appDrawerOrder.remove("folder:" + sourceFolder.id);
                appDrawerAlphabetical = false;
                persistAppDrawerLayout();
            } else if (currentFolderId == null) {
                if (insertAfter) moveRootEntryAfter(sourceId, target.id);
                else moveRootEntryBefore(sourceId, target.id);
            }
            return;
        }

        String sourcePackage = sourceId.substring(4);
        if (target.isFolder()) {
            if (findPackageFolder(sourcePackage) == target.folder) return;
            removeFromPackageFolder(sourcePackage);
            target.folder.packages.add(sourcePackage);
            appDrawerOrder.remove(sourceId);
            appDrawerAlphabetical = false;
            persistAppDrawerLayout();
            return;
        }

        String targetPackage = target.packageName;
        if (sourcePackage.equals(targetPackage)) return;
        AppFolder sourceParent = findPackageFolder(sourcePackage);
        AppFolder targetParent = findPackageFolder(targetPackage);
        if (sourceParent != null && sourceParent == targetParent) {
            sourceParent.packages.remove(sourcePackage);
            int targetIndex = sourceParent.packages.indexOf(targetPackage);
            sourceParent.packages.add(Math.max(0, targetIndex + (insertAfter ? 1 : 0)), sourcePackage);
            appDrawerAlphabetical = false;
            persistAppDrawerLayout();
        } else if (sourceParent == null && targetParent == null && !centerDrop) {
            if (insertAfter) moveRootEntryAfter(sourceId, target.id);
            else moveRootEntryBefore(sourceId, target.id);
        } else {
            createFolderFromApps(sourcePackage, targetPackage);
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private final class DashboardView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private float downX;
        private float downY;

        DashboardView(Context context) {
            super(context);
            setFocusable(true);
            setFocusableInTouchMode(true);
        }

        private void text(Canvas canvas, String value, float x, float baseline, float size,
                          int color, Typeface typeface, Paint.Align align) {
            paint.reset();
            paint.setAntiAlias(true);
            paint.setColor(color);
            paint.setTextSize(size);
            paint.setTypeface(typeface);
            paint.setTextAlign(align);
            canvas.drawText(value, x, baseline, paint);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float sx = getWidth() / 640f;
            float sy = getHeight() / 480f;
            float scale = Math.min(sx, sy);
            float dx = (getWidth() - 640f * scale) / 2f;
            float dy = (getHeight() - 480f * scale) / 2f;
            int save = canvas.save();
            canvas.translate(dx, dy);
            canvas.scale(scale, scale);
            canvas.drawColor(Color.BLACK);

            Locale ru = new Locale("ru", "RU");
            Date now = new Date();
            String time = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(now);
            String date = new SimpleDateFormat("EEE, d MMM", ru).format(now).replace(".", "").toUpperCase(ru);

            text(canvas, time, 320, 145, 76, Color.WHITE, Typeface.create("sans-serif-light", Typeface.NORMAL), Paint.Align.CENTER);
            text(canvas, date, 320, 186, 18, Color.rgb(145, 155, 165), Typeface.create("sans-serif-medium", Typeface.NORMAL), Paint.Align.CENTER);
            drawLine(canvas, 82, 220, 558, 220);

            drawCentered(canvas, "ШАГИ", 160, 263, 14, Color.rgb(145,155,165), Typeface.create("sans-serif-medium", Typeface.NORMAL));
            drawCentered(canvas, "ПУЛЬС", 320, 263, 14, Color.rgb(145,155,165), Typeface.create("sans-serif-medium", Typeface.NORMAL));
            drawCentered(canvas, "БАТАРЕЯ", 480, 263, 14, Color.rgb(145,155,165), Typeface.create("sans-serif-medium", Typeface.NORMAL));
            drawCentered(canvas, steps >= 0 ? String.valueOf(steps) : "—", 160, 315, 38, Color.WHITE, Typeface.create("sans-serif-light", Typeface.NORMAL));
            drawCentered(canvas, heartRate > 0 ? String.valueOf(heartRate) : "—", 320, 315, 38, Color.WHITE, Typeface.create("sans-serif-light", Typeface.NORMAL));
            int batteryColor = batteryPluggedIn
                    ? Color.rgb(115, 220, 155)
                    : batteryPercent <= LOW_BATTERY_THRESHOLD
                    ? Color.rgb(255, 105, 95)
                    : Color.WHITE;
            drawCentered(canvas, batteryPercent + "%", 480, 315, 38, batteryColor, Typeface.create("sans-serif-light", Typeface.NORMAL));
            drawCentered(canvas, "уд/мин", 320, 341, 12, Color.rgb(145,155,165), Typeface.create("sans-serif", Typeface.NORMAL));
            if (batteryPluggedIn) {
                drawBatteryBolt(canvas, 528, 297);
                drawCentered(canvas, batteryCharging ? "ЗАРЯДКА" : "ПОДКЛЮЧЕНО",
                        480, 341, 11, Color.rgb(115, 220, 155),
                        Typeface.create("sans-serif-medium", Typeface.NORMAL));
            } else if (batteryPercent <= LOW_BATTERY_THRESHOLD) {
                drawCentered(canvas, "НИЗКИЙ ЗАРЯД", 480, 341, 11, Color.rgb(255, 105, 95),
                        Typeface.create("sans-serif-medium", Typeface.NORMAL));
            }

            drawLine(canvas, 240, 238, 240, 350);
            drawLine(canvas, 400, 238, 400, 350);
            drawLine(canvas, 82, 376, 558, 376);
            drawAppButtons(canvas);

            canvas.restoreToCount(save);
        }

        private void drawCentered(Canvas canvas, String value, float x, float baseline, float size, int color, Typeface face) {
            text(canvas, value, x, baseline, size, color, face, Paint.Align.CENTER);
        }

        private void drawLine(Canvas canvas, float x1, float y1, float x2, float y2) {
            paint.reset();
            paint.setAntiAlias(true);
            paint.setColor(Color.rgb(38, 48, 55));
            paint.setStrokeWidth(1f);
            canvas.drawLine(x1, y1, x2, y2, paint);
        }

        private void drawBatteryBolt(Canvas canvas, float centerX, float centerY) {
            paint.reset();
            paint.setAntiAlias(true);
            paint.setColor(Color.rgb(115, 220, 155));
            paint.setStyle(Paint.Style.FILL);
            Path bolt = new Path();
            bolt.moveTo(centerX + 3, centerY - 12);
            bolt.lineTo(centerX - 6, centerY + 1);
            bolt.lineTo(centerX - 1, centerY + 1);
            bolt.lineTo(centerX - 4, centerY + 12);
            bolt.lineTo(centerX + 7, centerY - 3);
            bolt.lineTo(centerX + 2, centerY - 3);
            bolt.close();
            canvas.drawPath(bolt, paint);
        }

        private void drawAppButtons(Canvas canvas) {
            int shortcutCount = pinnedPackages.size() + 1;
            float firstX = 320f - (shortcutCount - 1) * 38f;
            for (int index = 0; index < shortcutCount; index++) {
                float centerX = firstX + index * 76f;
                if (index == 0) {
                    drawCameraIcon(canvas, centerX, 425);
                } else {
                    drawPinnedIcon(canvas, pinnedPackages.get(index - 1), centerX, 425);
                }
            }
            drawControlButton(canvas, 28, 425, "\u2212", removalMode);
            drawControlButton(canvas, 612, 425, "+", false);
        }

        private void drawCameraIcon(Canvas canvas, float centerX, float centerY) {
            paint.reset();
            paint.setAntiAlias(true);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(18, 24, 28));
            canvas.drawCircle(centerX, centerY, 26, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(Color.rgb(55, 68, 75));
            paint.setStrokeWidth(1.5f);
            canvas.drawCircle(centerX, centerY, 26, paint);

            // Camera outline and lens.
            paint.setStrokeWidth(2.4f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(Color.WHITE);
            RectF body = new RectF(centerX - 14, centerY - 11, centerX + 14, centerY + 10);
            canvas.drawRoundRect(body, 5, 5, paint);
            Path bump = new Path();
            bump.moveTo(centerX - 8, centerY - 11);
            bump.lineTo(centerX - 4, centerY - 16);
            bump.lineTo(centerX + 5, centerY - 16);
            bump.lineTo(centerX + 9, centerY - 11);
            canvas.drawPath(bump, paint);
            canvas.drawCircle(centerX, centerY, 6, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(centerX + 9, centerY - 6, 1.5f, paint);
        }

        private void drawPinnedIcon(Canvas canvas, String packageName, float centerX, float centerY) {
            paint.reset();
            paint.setAntiAlias(true);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(18, 24, 28));
            canvas.drawCircle(centerX, centerY, 26, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f);
            paint.setColor(Color.rgb(55, 68, 75));
            canvas.drawCircle(centerX, centerY, 26, paint);

            Drawable icon = shortcutIconCache.get(packageName);
            if (icon == null) {
                try {
                    icon = getPackageManager().getApplicationIcon(packageName);
                    shortcutIconCache.put(packageName, icon);
                } catch (PackageManager.NameNotFoundException ignored) {
                    return;
                }
            }
            int left = Math.round(centerX - 20);
            int top = Math.round(centerY - 20);
            icon.setBounds(left, top, left + 40, top + 40);
            icon.draw(canvas);

            if (removalMode && packageName.equals(pendingRemovalPackage)) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(3);
                paint.setColor(Color.rgb(255, 75, 75));
                canvas.drawCircle(centerX, centerY, 29, paint);
            }
        }

        private void drawControlButton(Canvas canvas, float centerX, float centerY, String symbol, boolean active) {
            paint.reset();
            paint.setAntiAlias(true);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(active ? Color.rgb(80, 25, 25) : Color.rgb(18, 24, 28));
            canvas.drawCircle(centerX, centerY, 17, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f);
            paint.setColor(active ? Color.rgb(255, 95, 95) : Color.rgb(70, 82, 90));
            canvas.drawCircle(centerX, centerY, 17, paint);
            text(canvas, symbol, centerX, centerY + 8, 24,
                    active ? Color.rgb(255, 115, 115) : Color.rgb(190, 200, 205),
                    Typeface.create("sans-serif-light", Typeface.NORMAL), Paint.Align.CENTER);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            float x = event.getX() * 640f / Math.max(1, getWidth());
            float y = event.getY() * 480f / Math.max(1, getHeight());
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                downX = x;
                downY = y;
                return true;
            }
            if (event.getAction() == MotionEvent.ACTION_UP) {
                float dy = y - downY;
                float dx = x - downX;
                if (dy < -55 && Math.abs(dy) > Math.abs(dx)) {
                    showAppDrawer();
                    return true;
                }
                if (Math.hypot(dx, dy) < 35) {
                    if (x > 170 && x < 470 && y > 86 && y < 158) {
                        launchClockApp();
                        return true;
                    }
                    if (Math.hypot(x - 28, y - 425) < 30) {
                        toggleRemovalMode();
                        return true;
                    }
                    if (Math.hypot(x - 612, y - 425) < 30) {
                        if (removalMode) {
                            removalMode = false;
                            pendingRemovalPackage = null;
                            invalidate();
                        }
                        showAppDrawer(true);
                        return true;
                    }
                    int shortcutCount = pinnedPackages.size() + 1;
                    float firstX = 320f - (shortcutCount - 1) * 38f;
                    for (int index = 0; index < shortcutCount; index++) {
                        float shortcutX = firstX + index * 76f;
                        if (Math.hypot(x - shortcutX, y - 425) < 34) {
                            handleShortcutTap(index);
                            return true;
                        }
                    }
                    if (x > 75 && x < 240 && y > 235 && y < 350) {
                        launchWatchActivity("com.hebs.mywatch3.StepActivity", "Шаги");
                    } else if (x > 240 && x < 400 && y > 235 && y < 350) {
                        launchWatchActivity("com.hebs.mywatch3.HartActivity", "Пульс");
                    }
                }
                return true;
            }
            return true;
        }
    }
}
