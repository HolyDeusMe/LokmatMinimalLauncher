package com.deusme.lokmatlauncher;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.BroadcastReceiver;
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
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

public class MainActivity extends Activity implements SensorEventListener {
    private static final int REQUEST_SENSORS = 41;
    private static final String TELEGRAM_PACKAGE = "org.telegram.messenger";
    private static final String VENDOR_STEP_SETTING = "watchStep";
    private static final String VENDOR_HEART_RATE_SETTING = "watcherLastHart";
    private static final int LOW_BATTERY_THRESHOLD = 15;
    private static final int MAX_HOME_SHORTCUTS = 7;
    private static final String HOME_PREFS = "home_shortcuts";
    private static final String HOME_PACKAGES_KEY = "packages";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SensorManager sensorManager;
    private Sensor stepSensor;
    private Sensor stepDetectorSensor;
    private Sensor heartSensor;
    private DashboardView dashboard;
    private final ArrayList<String> pinnedPackages = new ArrayList<>();
    private final Map<String, Drawable> shortcutIconCache = new HashMap<>();
    private boolean removalMode;
    private String pendingRemovalPackage;
    private int steps = -1;
    private int heartRate = -1;
    private int batteryPercent = 100;
    private boolean batteryPluggedIn;
    private boolean batteryCharging;
    private boolean vendorStepAvailable;
    private boolean vendorHeartRateAvailable;
    private boolean gotCounterReading;
    private boolean counterObservedStep;
    private float lastCounterRaw = Float.NaN;
    private long lastCounterEventAt;
    private boolean batteryReceiverRegistered;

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
        try {
            // Lokmat's Steps Count publishes its daily counter through this Settings.Secure key.
            int current = Settings.Secure.getInt(getContentResolver(), VENDOR_STEP_SETTING, -1);
            vendorStepAvailable = current >= 0;
            if (vendorStepAvailable) steps = current;
        } catch (SecurityException ignored) {
            vendorStepAvailable = false;
        }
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
            if (stepSensor != null) sensorManager.registerListener(this, stepSensor, SensorManager.SENSOR_DELAY_NORMAL);
            if (stepDetectorSensor != null) sensorManager.registerListener(this, stepDetectorSensor, SensorManager.SENSOR_DELAY_NORMAL);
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
            // TYPE_STEP_COUNTER reports its current cumulative count since boot.
            float raw = event.values[0];
            if (!Float.isNaN(lastCounterRaw) && raw > lastCounterRaw) counterObservedStep = true;
            lastCounterRaw = raw;
            lastCounterEventAt = SystemClock.elapsedRealtime();
            if (!vendorStepAvailable) steps = Math.max(0, Math.round(raw));
            gotCounterReading = true;
        } else if (event.sensor.getType() == Sensor.TYPE_STEP_DETECTOR
                && !vendorStepAvailable
                && (!gotCounterReading || !counterObservedStep)
                && SystemClock.elapsedRealtime() - lastCounterEventAt > 1500L) {
            // Fallback for firmware that exposes step-detection events but no counter updates.
            steps = Math.max(0, steps) + 1;
        } else if (event.sensor.getType() == Sensor.TYPE_HEART_RATE && event.values.length > 0) {
            int value = Math.round(event.values[0]);
            if (!vendorHeartRateAvailable && value > 0 && value < 250) heartRate = value;
            Log.i("LokmatSensors", "heart sample=" + value);
        }
        if (dashboard != null) dashboard.invalidate();
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    private void launchTelegram() {
        Intent intent = getPackageManager().getLaunchIntentForPackage(TELEGRAM_PACKAGE);
        if (intent == null) {
            Toast.makeText(this, "Telegram не найден", Toast.LENGTH_SHORT).show();
            return;
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
    }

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

    private void loadPinnedPackages() {
        String saved = getSharedPreferences(HOME_PREFS, MODE_PRIVATE).getString(HOME_PACKAGES_KEY, "");
        PackageManager pm = getPackageManager();
        if (saved.isEmpty()) return;
        for (String packageName : saved.split("\n")) {
            if (pinnedPackages.size() >= MAX_HOME_SHORTCUTS - 2) break;
            if (packageName.isEmpty()
                    || packageName.equals(TELEGRAM_PACKAGE)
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
        if (packageName.equals(TELEGRAM_PACKAGE) || isPinned(packageName)) {
            Toast.makeText(this, "Это приложение уже закреплено", Toast.LENGTH_SHORT).show();
            return;
        }
        if (pinnedPackages.size() + 2 >= MAX_HOME_SHORTCUTS) {
            Toast.makeText(this, "Максимум 7 ярлыков, включая Telegram и камеру", Toast.LENGTH_SHORT).show();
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
                Toast.makeText(this, "Telegram нельзя убрать с панели", Toast.LENGTH_SHORT).show();
            } else {
                launchTelegram();
            }
            return;
        }
        if (index == 1) {
            if (removalMode) {
                Toast.makeText(this, "Камеру нельзя убрать с панели", Toast.LENGTH_SHORT).show();
            } else {
                launchCamera();
            }
            return;
        }

        String packageName = pinnedPackages.get(index - 2);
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

    private void showAppDrawer(boolean addShortcutMode) {
        if (addShortcutMode && pinnedPackages.size() + 2 >= MAX_HOME_SHORTCUTS) {
            Toast.makeText(this, "На экране уже 7 ярлыков", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent query = new Intent(Intent.ACTION_MAIN, null);
        query.addCategory(Intent.CATEGORY_LAUNCHER);
        PackageManager pm = getPackageManager();
        List<ResolveInfo> resolved = pm.queryIntentActivities(query, 0);
        Map<String, ResolveInfo> unique = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ResolveInfo info : resolved) {
            String packageName = info.activityInfo.packageName;
            if (getPackageName().equals(packageName)) continue;
            if (addShortcutMode
                    && (TELEGRAM_PACKAGE.equals(packageName) || pinnedPackages.contains(packageName))) continue;
            unique.putIfAbsent(packageName, info);
        }
        final ArrayList<ResolveInfo> apps = new ArrayList<>(unique.values());
        if (apps.isEmpty()) return;
        apps.sort((left, right) -> String.CASE_INSENSITIVE_ORDER.compare(
                String.valueOf(left.loadLabel(pm)), String.valueOf(right.loadLabel(pm))));

        Dialog dialog = new Dialog(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(Color.BLACK);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), 0, dp(12), 0);
        TextView title = new TextView(this);
        title.setText(addShortcutMode ? "ДОБАВИТЬ НА ЭКРАН" : "\u041F\u0420\u0418\u041B\u041E\u0416\u0415\u041D\u0418\u042F");
        title.setTextColor(Color.rgb(145, 155, 165));
        title.setTextSize(12);
        title.setLetterSpacing(0.12f);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        TextView close = new TextView(this);
        close.setText("\u00D7");
        close.setTextColor(Color.WHITE);
        close.setTextSize(28);
        close.setGravity(Gravity.CENTER);
        header.addView(close, new LinearLayout.LayoutParams(dp(42), ViewGroup.LayoutParams.MATCH_PARENT));
        close.setOnClickListener(v -> dialog.dismiss());
        content.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));

        GridView grid = new GridView(this);
        grid.setNumColumns(4);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(dp(4));
        grid.setVerticalSpacing(dp(8));
        grid.setPadding(dp(10), dp(6), dp(10), dp(10));
        grid.setSelector(android.R.color.transparent);
        grid.setBackgroundColor(Color.BLACK);
        grid.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return apps.size(); }
            @Override public Object getItem(int position) { return apps.get(position); }
            @Override public long getItemId(int position) { return position; }

            @Override public View getView(int position, View recycled, ViewGroup parent) {
                LinearLayout cell = new LinearLayout(MainActivity.this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                cell.setPadding(dp(3), dp(6), dp(3), dp(4));
                ResolveInfo info = apps.get(position);

                ImageView icon = new ImageView(MainActivity.this);
                icon.setImageDrawable(info.loadIcon(pm));
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                cell.addView(icon, new LinearLayout.LayoutParams(dp(42), dp(42)));

                TextView label = new TextView(MainActivity.this);
                CharSequence name = info.loadLabel(pm);
                label.setText(name == null ? info.activityInfo.packageName : name);
                label.setTextColor(Color.WHITE);
                label.setTextSize(10);
                label.setGravity(Gravity.CENTER);
                label.setMaxLines(2);
                cell.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(30)));
                return cell;
            }
        });
        grid.setOnItemClickListener((parent, view, position, id) -> {
            ResolveInfo info = apps.get(position);
            String packageName = info.activityInfo.packageName;
            if (addShortcutMode) {
                addPinnedPackage(packageName);
                dialog.dismiss();
                return;
            }
            Intent launch = pm.getLaunchIntentForPackage(packageName);
            if (launch == null) {
                launch = new Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LAUNCHER)
                        .setComponent(new ComponentName(packageName, info.activityInfo.name));
            }
            try {
                startActivity(launch);
                dialog.dismiss();
            } catch (Exception ignored) {
                Toast.makeText(this, "Не удалось открыть приложение", Toast.LENGTH_SHORT).show();
            }
        });
        content.addView(grid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        dialog.setContentView(content);
        dialog.setCancelable(true);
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
            int shortcutCount = pinnedPackages.size() + 2;
            float firstX = 320f - (shortcutCount - 1) * 38f;
            for (int index = 0; index < shortcutCount; index++) {
                float centerX = firstX + index * 76f;
                if (index == 0) {
                    drawTelegramIcon(canvas, centerX, 425);
                } else if (index == 1) {
                    drawCameraIcon(canvas, centerX, 425);
                } else {
                    drawPinnedIcon(canvas, pinnedPackages.get(index - 2), centerX, 425);
                }
            }
            drawControlButton(canvas, 28, 425, "\u2212", removalMode);
            drawControlButton(canvas, 612, 425, "+", false);
        }

        private void drawTelegramIcon(Canvas canvas, float centerX, float centerY) {
            paint.reset();
            paint.setAntiAlias(true);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(0, 136, 204));
            canvas.drawCircle(centerX, centerY, 26, paint);

            // Telegram paper-plane mark.
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            Path plane = new Path();
            plane.moveTo(centerX - 14, centerY);
            plane.lineTo(centerX + 14, centerY - 12);
            plane.lineTo(centerX + 6, centerY + 13);
            plane.lineTo(centerX, centerY + 5);
            plane.lineTo(centerX - 6, centerY + 9);
            plane.lineTo(centerX - 4, centerY + 1);
            plane.close();
            canvas.drawPath(plane, paint);
            paint.setColor(Color.rgb(0, 136, 204));
            Path fold = new Path();
            fold.moveTo(centerX - 4, centerY + 1);
            fold.lineTo(centerX + 10, centerY - 8);
            fold.lineTo(centerX, centerY + 5);
            fold.close();
            canvas.drawPath(fold, paint);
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
                    int shortcutCount = pinnedPackages.size() + 2;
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
