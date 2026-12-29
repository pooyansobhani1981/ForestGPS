package org.pooyansobhani.forestgps;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.TypedValue;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public class MainActivity extends Activity implements LocationListener, SensorEventListener {

    // ---------- state ----------
    private LocationManager lm;
    private SensorManager sm;
    private Sensor rotSensor, accelSensor, magSensor;
    private final float[] gravity = new float[3], geomag = new float[3];
    private boolean haveGravity = false, haveGeomag = false;
    private int sensorAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH;
    private Location lastLoc;
    private int satUsed = 0, satSeen = 0;
    private final int[] satUsedByConstellation = new int[8]; // index = GnssStatus constellation type
    private float heading = -1; // degrees, -1 unknown
    private final float[] rotMat = new float[9];
    private final float[] orient = new float[3];

    private final List<JSONObject> waypoints = new ArrayList<>();
    private final List<JSONObject> tracks = new ArrayList<>(); // saved tracks
    private final List<JSONObject> areas = new ArrayList<>(); // saved named areas (unlimited)
    private boolean areaRecording = false, areaPaused = false;
    private final List<Location> areaPts = new ArrayList<>();
    private long areaStart = 0, areaPausedAt = 0, areaPausedTotal = 0;
    private double areaWalkDist = 0;
    private boolean recording = false;
    private final List<Location> trackPts = new ArrayList<>();
    private long trackStart = 0;
    private double trackDist = 0;

    private JSONObject gotoTarget = null;

    private boolean averaging = false;
    private final List<Location> avgPts = new ArrayList<>();
    private long avgStart = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private String lang = "en"; // en, fa, it

    // ---------- UI ----------
    private TextView tvTitle, tvStatus, tvUtm, tvLatLon, tvAccuracy, tvSatellites, tvDetail, tvGoto, tvTrack, tvArea;
    private TextView tvArrow, tvHeading, tvCalib;
    private CompassView compassView;
    private LinearLayout wpList, areaList;
    private Button btnSave, btnAvg, btnTrack, btnExport, btnLang, btnStopGoto, btnArea, btnAreaPause, btnAreaCancel;
    private MapView liveMap;
    private GnssStatus.Callback gnssCallback;
    private static final int REQ_LOC = 1;
    private static final int REQ_CREATE = 2;
    private String pendingExport = null;
    private byte[] pendingPng = null;
    private String pendingExportName = null;

    private String t(String en, String fa, String it) {
        if (lang.equals("fa")) return fa;
        if (lang.equals("it")) return it;
        return en;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        SharedPreferences prefs = getSharedPreferences("forestgps", MODE_PRIVATE);
        lang = prefs.getString("lang", "en");
        loadData(prefs);
        buildUi();
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sm != null) {
            rotSensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            accelSensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            magSensor = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            new AlertDialog.Builder(this)
                .setTitle("ForestGPS")
                .setMessage(t(
                    "ForestGPS needs your precise location to show UTM coordinates, save waypoints and guide you with GoTo. It works fully offline and sends nothing anywhere.",
                    "ForestGPS برای نمایش مختصات UTM، ثبت نقطه و راهنمایی GoTo به موقعیت دقیق شما نیاز دارد. کاملاً آفلاین کار می‌کند و چیزی را به جایی نمی‌فرستد.",
                    "ForestGPS ha bisogno della posizione precisa per mostrare le coordinate UTM, salvare punti e guidarti con GoTo. Funziona completamente offline e non invia nulla."))
                .setPositiveButton("OK", (d, w) -> requestPermissions(
                    new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_LOC))
                .setCancelable(false).show();
        } else {
            startLocation();
        }
        refreshAll();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_LOC && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) startLocation();
        else toast(t("Location permission denied. GPS cannot work.",
                     "اجازهٔ موقعیت داده نشد. GPS کار نمی‌کند.",
                     "Permesso posizione negato. Il GPS non può funzionare."));
    }

    private void startLocation() {
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper());
            try {
                if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                    lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000, 0, this, Looper.getMainLooper());
            } catch (Exception ignored) {}
            gnssCallback = new GnssStatus.Callback() {
                @Override public void onSatelliteStatusChanged(GnssStatus s) {
                    satSeen = s.getSatelliteCount(); satUsed = 0;
                    java.util.Arrays.fill(satUsedByConstellation, 0);
                    for (int i = 0; i < satSeen; i++) {
                        if (s.usedInFix(i)) {
                            satUsed++;
                            int c = s.getConstellationType(i);
                            if (c >= 0 && c < satUsedByConstellation.length)
                                satUsedByConstellation[c]++;
                        }
                    }
                    runOnUiThread(() -> refreshSatellites());
                }
            };
            lm.registerGnssStatusCallback(gnssCallback, handler);
            Location l = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (l != null) onLocationChanged(l);
        } catch (SecurityException e) {
            toast("No location permission");
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (sm == null) return;
        if (rotSensor != null) {
            sm.registerListener(this, rotSensor, SensorManager.SENSOR_DELAY_UI);
        } else {
            // Fallback: accelerometer + magnetometer compass
            if (accelSensor != null) sm.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_UI);
            if (magSensor != null) sm.registerListener(this, magSensor, SensorManager.SENSOR_DELAY_UI);
        }
    }
    @Override protected void onPause() {
        super.onPause();
        if (sm != null) sm.unregisterListener(this);
    }

    // ---------- UI building ----------
    private TextView tv(String s, float size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s); v.setTextSize(size); v.setTextColor(color);
        v.setPadding(24, 8, 24, 8);
        if (bold) v.setTypeface(null, android.graphics.Typeface.BOLD);
        return v;
    }
    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    // Shiny/glossy button background: saturated vertical gradient (bright top,
    // deep bottom), a translucent white gloss band over the top half, bright rim.
    private LayerDrawable glossy(int top, int mid, int bottom) {
        GradientDrawable base = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, mid, bottom});
        base.setCornerRadius(dp(18));
        base.setStroke(dp(1.5f), Color.argb(160, 255, 255, 255));
        GradientDrawable gloss = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.argb(110, 255, 255, 255), Color.argb(0, 255, 255, 255)});
        gloss.setCornerRadius(dp(18));
        LayerDrawable layers = new LayerDrawable(new android.graphics.drawable.Drawable[]{base, gloss});
        // gloss covers only the top half
        layers.setLayerInset(1, dp(2), dp(2), dp(2), dp(34));
        return layers;
    }

    private Button bigBtn(String s, int top, int mid, int bottom) {
        Button btn = new Button(this);
        btn.setText(s);
        btn.setAllCaps(false);
        btn.setTextColor(Color.WHITE);
        btn.setTypeface(null, android.graphics.Typeface.BOLD);
        btn.setShadowLayer(3f, 0f, 2f, Color.argb(140, 0, 0, 0));
        btn.setBackground(glossy(top, mid, bottom));
        btn.setElevation(dp(6));
        btn.setGravity(Gravity.CENTER);
        btn.setIncludeFontPadding(true);
        btn.setMaxLines(2);
        btn.setPadding(dp(18), dp(10), dp(18), dp(12));
        // Shrink text automatically so it always fits inside the button (EN/FA/IT)
        btn.setAutoSizeTextTypeUniformWithConfiguration(13, 20, 1, TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(72));
        lp.setMargins(dp(14), dp(7), dp(14), dp(7));
        btn.setLayoutParams(lp);
        return btn;
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        GradientDrawable bg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.rgb(13, 84, 55), Color.rgb(7, 52, 36), Color.rgb(4, 34, 24)});
        scroll.setBackground(bg);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, 96); // bottom padding so Export clears nav bar
        scroll.addView(root, new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvTitle = tv("🌲 ForestGPS", 32, Color.WHITE, true);
        tvTitle.setShadowLayer(4f, 0f, 3f, Color.argb(160, 0, 0, 0));
        root.addView(tvTitle);
        btnLang = bigBtn("EN | فارسی | IT", Color.rgb(38, 198, 170), Color.rgb(0, 150, 136), Color.rgb(0, 105, 92));
        btnLang.setOnClickListener(v -> {
            lang = lang.equals("en") ? "fa" : lang.equals("fa") ? "it" : "en";
            getSharedPreferences("forestgps", MODE_PRIVATE).edit().putString("lang", lang).apply();
            buildUi(); refreshAll();
        });
        root.addView(btnLang);

        tvStatus = tv("", 18, Color.rgb(255, 213, 79), false);
        root.addView(tvStatus);
        // UTM block with a real offline compass beside it:
        // EN/IT compass on the right, FA (RTL) compass on the left.
        LinearLayout utmRow = new LinearLayout(this);
        utmRow.setOrientation(LinearLayout.HORIZONTAL);
        utmRow.setGravity(Gravity.CENTER_VERTICAL);
        tvUtm = tv("UTM —", 32, Color.WHITE, true);
        tvUtm.setMaxLines(3);
        tvUtm.setAutoSizeTextTypeUniformWithConfiguration(20, 32, 1, TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams utmLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tvUtm.setLayoutParams(utmLp);
        LinearLayout compassCol = new LinearLayout(this);
        compassCol.setOrientation(LinearLayout.VERTICAL);
        compassCol.setGravity(Gravity.CENTER_HORIZONTAL);
        compassView = new CompassView(this);
        LinearLayout.LayoutParams cvLp = new LinearLayout.LayoutParams(dp(152), dp(152));
        compassView.setLayoutParams(cvLp);
        compassCol.addView(compassView);
        tvHeading = tv("", 17, Color.rgb(255, 224, 130), true);
        tvHeading.setGravity(Gravity.CENTER);
        tvHeading.setPadding(dp(2), dp(2), dp(2), 0);
        compassCol.addView(tvHeading);
        tvCalib = tv(t("↻ Move phone in a figure-8 to calibrate",
                       "↻ گوشی را به شکل ۸ حرکت دهید تا کالیبره شود",
                       "↻ Muovi il telefono a forma di 8 per calibrare"),
                     12, Color.rgb(255, 213, 79), false);
        tvCalib.setGravity(Gravity.CENTER);
        tvCalib.setPadding(dp(2), 0, dp(2), dp(4));
        tvCalib.setVisibility(View.GONE);
        compassCol.addView(tvCalib);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(dp(164), ViewGroup.LayoutParams.WRAP_CONTENT);
        colLp.setMargins(dp(4), dp(4), dp(10), dp(4));
        compassCol.setLayoutParams(colLp);
        if (lang.equals("fa")) { utmRow.addView(compassCol); utmRow.addView(tvUtm); }
        else { utmRow.addView(tvUtm); utmRow.addView(compassCol); }
        root.addView(utmRow);
        refreshCompass();
        tvLatLon = tv("", 19, Color.rgb(220, 245, 224), false);
        root.addView(tvLatLon);
        tvAccuracy = tv("", 20, Color.rgb(220, 245, 224), true);
        root.addView(tvAccuracy);
        // Big, explicit satellite line — how many satellites we are connected to.
        tvSatellites = tv("", 22, Color.rgb(179, 229, 252), true);
        tvSatellites.setLineSpacing(0f, 1.15f);
        root.addView(tvSatellites);
        tvDetail = tv("", 18, Color.rgb(220, 245, 224), false);
        root.addView(tvDetail);

        btnSave = bigBtn(t("📍 Save waypoint", "📍 ثبت نقطه", "📍 Salva punto"), Color.rgb(139, 224, 74), Color.rgb(46, 184, 74), Color.rgb(27, 122, 46));
        btnSave.setOnClickListener(v -> saveWaypointDialog(null));
        root.addView(btnSave);

        btnAvg = bigBtn(t("◎ Average point (30 s)", "◎ میانگین‌گیری نقطه (۳۰ ثانیه)", "◎ Media punto (30 s)"), Color.rgb(79, 195, 247), Color.rgb(30, 136, 229), Color.rgb(13, 84, 168));
        btnAvg.setOnClickListener(v -> toggleAverage());
        root.addView(btnAvg);

        tvArrow = tv("➤", 90, Color.rgb(255, 213, 79), true);
        tvArrow.setGravity(Gravity.CENTER);
        tvArrow.setVisibility(View.GONE);
        root.addView(tvArrow);
        tvGoto = tv("", 24, Color.rgb(255, 213, 79), true);
        tvGoto.setGravity(Gravity.CENTER);
        tvGoto.setVisibility(View.GONE);
        root.addView(tvGoto);
        btnStopGoto = bigBtn(t("Stop GoTo", "توقف GoTo", "Ferma GoTo"), Color.rgb(255, 138, 101), Color.rgb(229, 57, 53), Color.rgb(160, 28, 28));
        btnStopGoto.setVisibility(View.GONE);
        btnStopGoto.setOnClickListener(v -> { gotoTarget = null; refreshAll(); });
        root.addView(btnStopGoto);

        btnTrack = bigBtn("", Color.rgb(206, 147, 216), Color.rgb(142, 36, 170), Color.rgb(90, 20, 120));
        btnTrack.setOnClickListener(v -> toggleTrack());
        root.addView(btnTrack);
        tvTrack = tv("", 18, Color.rgb(225, 190, 231), false);
        root.addView(tvTrack);

        btnArea = bigBtn("", Color.rgb(255, 213, 79), Color.rgb(245, 166, 35), Color.rgb(191, 110, 0));
        btnArea.setOnClickListener(v -> toggleArea());
        root.addView(btnArea);
        btnAreaPause = bigBtn("", Color.rgb(255, 171, 145), Color.rgb(240, 98, 60), Color.rgb(180, 55, 25));
        btnAreaPause.setVisibility(View.GONE);
        btnAreaPause.setOnClickListener(v -> pauseArea());
        root.addView(btnAreaPause);
        btnAreaCancel = bigBtn(t("✕ Cancel area", "✕ لغو محدوده", "✕ Annulla area"), Color.rgb(176,190,197), Color.rgb(96,125,139), Color.rgb(55,71,79));
        btnAreaCancel.setVisibility(View.GONE);
        btnAreaCancel.setOnClickListener(v -> cancelArea());
        root.addView(btnAreaCancel);
        tvArea = tv("", 19, Color.rgb(255, 236, 179), true);
        root.addView(tvArea);
        liveMap = new MapView(this);
        liveMap.setVisibility(View.GONE);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360));
        mlp.setMargins(dp(14), dp(6), dp(14), dp(6));
        liveMap.setLayoutParams(mlp);
        root.addView(liveMap);

        root.addView(tv(t("Areas — tap = map, long press = delete",
                          "محدوده‌ها — لمس = نقشه، نگه‌داشتن = حذف",
                          "Aree — tocca = mappa, pressione lunga = elimina"),
                        20, Color.WHITE, true));
        areaList = new LinearLayout(this);
        areaList.setOrientation(LinearLayout.VERTICAL);
        root.addView(areaList);

        root.addView(tv(t("Waypoints — tap = GoTo, long press = delete",
                          "نقطه‌ها — لمس = GoTo، نگه‌داشتن = حذف",
                          "Punti — tocca = GoTo, pressione lunga = elimina"),
                        20, Color.WHITE, true));
        wpList = new LinearLayout(this);
        wpList.setOrientation(LinearLayout.VERTICAL);
        root.addView(wpList);

        btnExport = bigBtn(t("⬆ Export GPX / CSV", "⬆ خروجی GPX / CSV", "⬆ Esporta GPX / CSV"), Color.rgb(77, 208, 225), Color.rgb(0, 172, 193), Color.rgb(0, 110, 128));
        btnExport.setOnClickListener(v -> exportDialog());
        root.addView(btnExport);

        root.addView(tv(t("Offline. No account. Nothing is sent anywhere. Accuracy under forest canopy is typically 3–10 m.",
                          "آفلاین. بدون حساب کاربری. چیزی به جایی فرستاده نمی‌شود. دقت زیر تاج جنگل معمولاً ۳ تا ۱۰ متر است.",
                          "Offline. Nessun account. Nulla viene inviato. La precisione sotto la chioma è in genere 3–10 m."),
                        15, Color.rgb(190, 235, 198), false));
        setContentView(scroll);
    }

    // ---------- location ----------
    @Override public void onLocationChanged(Location loc) {
        if (loc == null) return;
        // prefer GPS fixes; accept network only if we have nothing recent
        if (lastLoc != null && LocationManager.NETWORK_PROVIDER.equals(loc.getProvider())
                && System.currentTimeMillis() - lastLoc.getTime() < 10000
                && LocationManager.GPS_PROVIDER.equals(lastLoc.getProvider())) return;
        lastLoc = loc;
        if (recording) {
            if (!trackPts.isEmpty()) {
                float d = trackPts.get(trackPts.size() - 1).distanceTo(loc);
                if (d >= 2) { trackDist += d; trackPts.add(new Location(loc)); }
            } else trackPts.add(new Location(loc));
        }
        if (areaRecording && !areaPaused) {
            if (!areaPts.isEmpty()) {
                float d = areaPts.get(areaPts.size() - 1).distanceTo(loc);
                if (d >= 2.5f) { areaWalkDist += d; areaPts.add(new Location(loc)); }
            } else areaPts.add(new Location(loc));
        }
        if (averaging) avgPts.add(new Location(loc));
        refreshAll();
    }
    @Override public void onProviderEnabled(String p) { refreshAll(); }
    @Override public void onProviderDisabled(String p) { refreshAll(); }
    @Override public void onStatusChanged(String p, int s, Bundle e) {}

    @Override public void onSensorChanged(SensorEvent e) {
        float az;
        if (e.sensor.getType() == Sensor.TYPE_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(rotMat, e.values);
            SensorManager.getOrientation(rotMat, orient);
            az = (float) Math.toDegrees(orient[0]);
        } else {
            // Accelerometer + magnetometer fallback, low-pass filtered
            float[] target = e.sensor.getType() == Sensor.TYPE_ACCELEROMETER ? gravity : geomag;
            for (int i = 0; i < 3; i++) target[i] += 0.2f * (e.values[i] - target[i]);
            if (e.sensor.getType() == Sensor.TYPE_ACCELEROMETER) haveGravity = true; else haveGeomag = true;
            if (!haveGravity || !haveGeomag) return;
            float[] incl = new float[9];
            if (!SensorManager.getRotationMatrix(rotMat, incl, gravity, geomag)) return;
            SensorManager.getOrientation(rotMat, orient);
            az = (float) Math.toDegrees(orient[0]);
        }
        if (az < 0) az += 360;
        // Magnetic -> true north using offline declination model
        if (lastLoc != null) {
            GeomagneticField gf = new GeomagneticField(
                (float) lastLoc.getLatitude(), (float) lastLoc.getLongitude(),
                (float) lastLoc.getAltitude(), System.currentTimeMillis());
            az += gf.getDeclination();
        }
        az = (az % 360 + 360) % 360;
        // Circular low-pass smoothing so the dial glides instead of jittering.
        // The same smoothed true heading drives the compass and the GoTo arrow.
        if (heading < 0) heading = az;
        else {
            float delta = ((az - heading + 540) % 360) - 180;
            heading = (heading + delta * 0.18f + 360) % 360;
        }
        refreshCompass();
        if (gotoTarget != null) refreshGoto();
    }
    @Override public void onAccuracyChanged(Sensor s, int a) {
        sensorAccuracy = a;
        refreshCompass();
    }

    // 8-wind cardinal name in the current language
    private String cardinalName(float deg) {
        int i = Math.round(((deg % 360) + 360) % 360 / 45f) % 8;
        String[] en = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        String[] it = {"N", "NE", "E", "SE", "S", "SO", "O", "NO"};
        String[] fa = {"شمال", "شمال‌شرقی", "شرق", "جنوب‌شرقی",
                       "جنوب", "جنوب‌غربی", "غرب", "شمال‌غربی"};
        return lang.equals("fa") ? fa[i] : lang.equals("it") ? it[i] : en[i];
    }

    private void refreshCompass() {
        if (compassView != null) compassView.setHeading(heading);
        if (tvHeading != null) {
            if (heading < 0) {
                tvHeading.setText(t("Compass…", "قطب‌نما…", "Bussola…"));
            } else {
                int d = Math.round(heading) % 360;
                String deg = lang.equals("fa") ? num(d) : String.format(Locale.US, "%03d", d);
                tvHeading.setText(deg + "° " + cardinalName(heading) + "\n"
                    + t("True N", "شمال حقیقی", "Nord vero"));
            }
        }
        if (tvCalib != null)
            tvCalib.setVisibility(sensorAccuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW
                ? View.VISIBLE : View.GONE);
    }

    // Real offline compass dial: deep-green shiny face, gold ring, red north
    // needle tip. The dial rotates so N points to true north; a fixed gold
    // marker at the top shows the direction the phone is facing.
    private class CompassView extends View {
        private float hdg = -1;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        CompassView(Context c) { super(c); }
        void setHeading(float h) { hdg = h; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(cx, cy) - dp(13); // room for fixed top marker
            // shiny deep-green face
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new RadialGradient(cx - r * 0.35f, cy - r * 0.4f, r * 1.5f,
                new int[]{Color.rgb(27, 110, 72), Color.rgb(10, 62, 42), Color.rgb(5, 36, 25)},
                null, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, paint);
            paint.setShader(null);
            // gold rim + inner ring
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(3));
            paint.setColor(Color.rgb(255, 202, 40));
            c.drawCircle(cx, cy, r - dp(1.5f), paint);
            paint.setStrokeWidth(dp(1));
            paint.setColor(Color.argb(120, 255, 224, 130));
            c.drawCircle(cx, cy, r * 0.86f, paint);

            float rot = hdg < 0 ? 0 : -hdg;
            c.save();
            c.rotate(rot, cx, cy);
            // ticks every 10°, longer + gold every 30°
            for (int d = 0; d < 360; d += 10) {
                boolean major = d % 30 == 0;
                paint.setStrokeWidth(dp(major ? 2.2f : 1.1f));
                paint.setColor(major ? Color.rgb(255, 224, 130) : Color.argb(170, 220, 245, 224));
                double a = Math.toRadians(d - 90);
                float r1 = r * (major ? 0.76f : 0.81f), r2 = r * 0.86f;
                c.drawLine(cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                           cx + (float) Math.cos(a) * r2, cy + (float) Math.sin(a) * r2, paint);
            }
            // needle along N-S axis of the dial: red north half, white south half
            paint.setStyle(Paint.Style.FILL);
            Path north = new Path();
            north.moveTo(cx, cy - r * 0.68f);
            north.lineTo(cx - r * 0.11f, cy);
            north.lineTo(cx + r * 0.11f, cy);
            north.close();
            paint.setColor(Color.rgb(229, 57, 53));
            c.drawPath(north, paint);
            Path south = new Path();
            south.moveTo(cx, cy + r * 0.68f);
            south.lineTo(cx - r * 0.11f, cy);
            south.lineTo(cx + r * 0.11f, cy);
            south.close();
            paint.setColor(Color.rgb(245, 245, 245));
            c.drawPath(south, paint);
            // cardinal letters, kept upright
            String[] letters = lang.equals("it")
                ? new String[]{"N", "E", "S", "O"}
                : new String[]{"N", "E", "S", "W"};
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            for (int i = 0; i < 4; i++) {
                double a = Math.toRadians(i * 90 - 90);
                float lx = cx + (float) Math.cos(a) * r * 0.60f;
                float ly = cy + (float) Math.sin(a) * r * 0.60f;
                paint.setTextSize(r * (i == 0 ? 0.34f : 0.27f));
                paint.setColor(i == 0 ? Color.rgb(255, 82, 82) : Color.WHITE);
                c.save();
                c.translate(lx, ly);
                c.rotate(-rot);
                Paint.FontMetrics fm = paint.getFontMetrics();
                c.drawText(letters[i], 0, -(fm.ascent + fm.descent) / 2f, paint);
                c.restore();
            }
            c.restore();
            // centre cap
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(255, 202, 40));
            c.drawCircle(cx, cy, dp(6), paint);
            paint.setColor(Color.rgb(10, 62, 42));
            c.drawCircle(cx, cy, dp(2.6f), paint);
            // fixed gold lubber marker at top = facing direction
            Path marker = new Path();
            marker.moveTo(cx, cy - r + dp(1));
            marker.lineTo(cx - dp(8), cy - r - dp(1) - dp(9));
            marker.lineTo(cx + dp(8), cy - r - dp(1) - dp(9));
            marker.close();
            paint.setColor(Color.rgb(255, 202, 40));
            c.drawPath(marker, paint);
        }
    }

    // ---------- UTM (WGS84) ----------
    static double[] latLonToUtm(double lat, double lon) {
        double a = 6378137.0, f = 1 / 298.257223563;
        double k0 = 0.9996;
        int zone = (int) Math.floor((lon + 180) / 6) + 1;
        double lon0 = Math.toRadians((zone - 1) * 6 - 180 + 3);
        double phi = Math.toRadians(lat), lam = Math.toRadians(lon);
        double e2 = f * (2 - f), ep2 = e2 / (1 - e2);
        double sinP = Math.sin(phi), cosP = Math.cos(phi), tanP = Math.tan(phi);
        double N = a / Math.sqrt(1 - e2 * sinP * sinP);
        double T = tanP * tanP, C = ep2 * cosP * cosP, A = cosP * (lam - lon0);
        double M = a * ((1 - e2 / 4 - 3 * e2 * e2 / 64 - 5 * Math.pow(e2, 3) / 256) * phi
            - (3 * e2 / 8 + 3 * e2 * e2 / 32 + 45 * Math.pow(e2, 3) / 1024) * Math.sin(2 * phi)
            + (15 * e2 * e2 / 256 + 45 * Math.pow(e2, 3) / 1024) * Math.sin(4 * phi)
            - (35 * Math.pow(e2, 3) / 3072) * Math.sin(6 * phi));
        double x = k0 * N * (A + (1 - T + C) * Math.pow(A, 3) / 6
            + (5 - 18 * T + T * T + 72 * C - 58 * ep2) * Math.pow(A, 5) / 120) + 500000;
        double y = k0 * (M + N * tanP * (A * A / 2 + (5 - T + 9 * C + 4 * C * C) * Math.pow(A, 4) / 24
            + (61 - 58 * T + T * T + 600 * C - 330 * ep2) * Math.pow(A, 6) / 720));
        if (lat < 0) y += 10000000;
        return new double[]{zone, x, y};
    }

    // ---------- refresh ----------
    private void refreshAll() {
        if (tvUtm == null) return;
        boolean gpsOn = lm != null && lm.isProviderEnabled(LocationManager.GPS_PROVIDER);
        if (!gpsOn) tvStatus.setText(t("⚠ GPS is OFF — turn on Location/GPS on the phone.",
            "⚠ GPS خاموش است — موقعیت/GPS گوشی را روشن کنید.",
            "⚠ GPS spento — attiva la posizione sul telefono."));
        else if (lastLoc == null) tvStatus.setText(t("Searching satellites… go under open sky.",
            "در حال جستجوی ماهواره… زیر آسمان باز بروید.",
            "Ricerca satelliti… vai sotto il cielo aperto."));
        else if (!LocationManager.GPS_PROVIDER.equals(lastLoc.getProvider()))
            tvStatus.setText(t("Network position — waiting for GPS fix…",
                "موقعیت شبکه‌ای — منتظر موقعیت GPS…",
                "Posizione di rete — in attesa del fix GPS…"));
        else tvStatus.setText(t("GPS fix ✓", "موقعیت GPS ✓", "Fix GPS ✓"));

        if (lastLoc != null) {
            double[] utm = latLonToUtm(lastLoc.getLatitude(), lastLoc.getLongitude());
            tvUtm.setText(String.format(Locale.US, "UTM %d%s\nX %.0f\nY %.0f",
                (int) utm[0], lastLoc.getLatitude() >= 0 ? "N" : "S", utm[1], utm[2]));
            tvLatLon.setText(t("Lat ", "عرض جغرافیایی ", "Lat ")
                + String.format(Locale.US, "%.6f", lastLoc.getLatitude())
                + t("   Lon ", "   طول جغرافیایی ", "   Lon ")
                + String.format(Locale.US, "%.6f", lastLoc.getLongitude()));
        }
        refreshDetail();
        refreshGoto();
        refreshTrack();
        refreshArea();
        refreshWpList();
        refreshAreaList();
    }

    // Persian digits in FA so the satellite counts read naturally.
    private String num(int n) {
        String s = String.valueOf(n);
        if (!lang.equals("fa")) return s;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            sb.append(ch >= '0' && ch <= '9' ? (char) ('۰' + (ch - '0')) : ch);
        }
        return sb.toString();
    }

    // Big explicit satellite display: connected (used in fix) count first,
    // then seen count, then per-constellation used counts on a second line.
    // Shown even before the first fix, so the waiting state is honest.
    private void refreshSatellites() {
        if (tvSatellites == null) return;
        StringBuilder sb = new StringBuilder();
        if (satUsed > 0) {
            sb.append(t("🛰 Connected to ", "🛰 متصل به ", "🛰 Collegato a "))
              .append(num(satUsed))
              .append(t(" satellites (", " ماهواره (", " satelliti ("))
              .append(num(satSeen))
              .append(t(" seen)", " دیده‌شده)", " visti)"));
            // Per-constellation used counts, main systems first.
            int[] order = {GnssStatus.CONSTELLATION_GPS, GnssStatus.CONSTELLATION_GALILEO,
                GnssStatus.CONSTELLATION_GLONASS, GnssStatus.CONSTELLATION_BEIDOU,
                GnssStatus.CONSTELLATION_QZSS, GnssStatus.CONSTELLATION_SBAS,
                GnssStatus.CONSTELLATION_IRNSS};
            String[] names = {"", "GPS", "SBAS", "GLONASS", "QZSS", "BeiDou", "Galileo", "IRNSS"};
            StringBuilder line = new StringBuilder();
            for (int c : order) {
                if (c < satUsedByConstellation.length && satUsedByConstellation[c] > 0) {
                    if (line.length() > 0) line.append(" · ");
                    line.append(names[c]).append(" ").append(num(satUsedByConstellation[c]));
                }
            }
            if (line.length() > 0) sb.append("\n").append(line);
        } else if (satSeen > 0) {
            sb.append(t("🛰 ", "🛰 ", "🛰 "))
              .append(num(satSeen))
              .append(t(" satellites seen — waiting to connect…",
                        " ماهواره دیده‌شده — منتظر اتصال…",
                        " satelliti visti — in attesa di collegamento…"));
        } else {
            sb.append(t("🛰 Searching satellites…",
                        "🛰 در حال جستجوی ماهواره…",
                        "🛰 Ricerca satelliti…"));
        }
        tvSatellites.setText(sb.toString());
    }

    private void refreshDetail() {
        if (tvDetail == null) return;
        refreshSatellites();
        if (lastLoc == null) { tvDetail.setText(""); if (tvAccuracy != null) tvAccuracy.setText(""); return; }
        // accuracy line, colour-coded: green ≤10 m, yellow 11–30 m, red >30 m
        if (tvAccuracy != null) {
            if (lastLoc.hasAccuracy()) {
                float acc = lastLoc.getAccuracy();
                int col = acc <= 10 ? Color.rgb(105, 240, 174)
                        : acc <= 30 ? Color.rgb(255, 213, 79)
                        : Color.rgb(255, 82, 82);
                tvAccuracy.setTextColor(col);
                String txt = t("Accuracy ±", "دقت ±", "Precisione ±")
                    + String.format(Locale.US, "%.0f m", acc);
                if (acc > 30) txt += "  ⚠ " + t("poor — go outdoors / wait",
                    "ضعیف — بیرون بروید / صبر کنید", "scarsa — vai fuori / aspetta");
                else if (acc > 10) txt += "  " + t("(fair)", "(متوسط)", "(discreta)");
                tvAccuracy.setText(txt);
            } else {
                tvAccuracy.setTextColor(Color.rgb(220, 245, 224));
                tvAccuracy.setText(t("Accuracy —", "دقت —", "Precisione —"));
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append(t("Alt ", "ارتفاع ", "Alt "))
          .append(lastLoc.hasAltitude() ? String.format(Locale.US, "%.0f m", lastLoc.getAltitude()) : "—");
        sb.append("\n").append(t("Speed ", "سرعت ", "Velocità "))
          .append(lastLoc.hasSpeed() ? String.format(Locale.US, "%.1f km/h", lastLoc.getSpeed() * 3.6) : "—");
        sb.append("   ").append(t("Bearing ", "جهت ", "Direzione "))
          .append(lastLoc.hasBearing() ? String.format(Locale.US, "%.0f°", lastLoc.getBearing()) : "—");
        if (averaging) {
            long sec = (System.currentTimeMillis() - avgStart) / 1000;
            sb.append("\n◎ ").append(t("Averaging… ", "میانگین‌گیری… ", "Media in corso… "))
              .append(sec).append("s, ").append(avgPts.size()).append(" fixes");
        }
        tvDetail.setText(sb.toString());
    }

    private void refreshGoto() {
        if (tvGoto == null) return;
        if (gotoTarget == null) {
            tvGoto.setText(""); tvGoto.setVisibility(View.GONE);
            tvArrow.setVisibility(View.GONE);
            if (btnStopGoto != null) btnStopGoto.setVisibility(View.GONE);
            return;
        }
        tvArrow.setVisibility(View.VISIBLE);
        tvGoto.setVisibility(View.VISIBLE);
        if (btnStopGoto != null) btnStopGoto.setVisibility(View.VISIBLE);
        String name = gotoTarget.optString("name", "?");
        if (lastLoc == null) { tvGoto.setText("GoTo " + name + " — " + t("waiting GPS", "منتظر GPS", "attesa GPS")); return; }
        Location target = new Location("");
        target.setLatitude(gotoTarget.optDouble("lat"));
        target.setLongitude(gotoTarget.optDouble("lon"));
        float dist = lastLoc.distanceTo(target);
        float brg = lastLoc.bearingTo(target);
        if (brg < 0) brg += 360;
        float hdg = heading >= 0 ? heading : (lastLoc.hasBearing() && lastLoc.getSpeed() > 0.5 ? lastLoc.getBearing() : -1);
        if (hdg >= 0) tvArrow.setRotation(brg - hdg - 90);
        String distTxt = dist < 1000 ? String.format(Locale.US, "%.0f m", dist)
                                     : String.format(Locale.US, "%.2f km", dist / 1000);
        String eta = "";
        if (lastLoc.hasSpeed() && lastLoc.getSpeed() > 0.5) {
            long mins = Math.round(dist / lastLoc.getSpeed() / 60.0);
            eta = "  ~" + mins + " min";
        }
        tvGoto.setText("GoTo " + name + "\n" + distTxt + eta
            + "\n" + t("bearing ", "جهت ", "direzione ") + String.format(Locale.US, "%.0f°", brg)
            + (dist < 10 ? "\n🎯 " + t("You are here!", "رسیدید!", "Sei arrivato!") : ""));
    }

    private void refreshTrack() {
        if (btnTrack == null) return;
        btnTrack.setText(recording
            ? t("⏹ Stop track", "⏹ توقف مسیر", "⏹ Ferma traccia")
            : t("▶ Start track", "▶ شروع مسیر", "▶ Avvia traccia"));
        if (recording) {
            long sec = (System.currentTimeMillis() - trackStart) / 1000;
            tvTrack.setText(String.format(Locale.US, "● %d pts, %.0f m, %d:%02d",
                trackPts.size(), trackDist, sec / 60, sec % 60));
        } else {
            tvTrack.setText(t("Saved tracks: ", "مسیرهای ذخیره‌شده: ", "Tracce salvate: ") + tracks.size());
        }
    }

    private void refreshWpList() {
        if (wpList == null) return;
        wpList.removeAllViews();
        for (int i = 0; i < waypoints.size(); i++) {
            final int idx = i;
            JSONObject w = waypoints.get(i);
            String label = w.optString("name") + "  [" + w.optString("type") + "]  UTM "
                + w.optInt("zone") + "  X " + Math.round(w.optDouble("x")) + "  Y " + Math.round(w.optDouble("y"));
            if (lastLoc != null) {
                Location tl = new Location("");
                tl.setLatitude(w.optDouble("lat")); tl.setLongitude(w.optDouble("lon"));
                label += "  (" + Math.round(lastLoc.distanceTo(tl)) + " m)";
            }
            Button btn = bigBtn(label, Color.rgb(67, 160, 120), Color.rgb(38, 110, 84), Color.rgb(24, 72, 54));
            btn.setAutoSizeTextTypeUniformWithConfiguration(12, 16, 1, TypedValue.COMPLEX_UNIT_SP);
            btn.getLayoutParams().height = dp(60);
            btn.setOnClickListener(v -> { gotoTarget = waypoints.get(idx); refreshAll();
                toast("GoTo " + waypoints.get(idx).optString("name")); });
            btn.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                    .setMessage(t("Delete ", "حذف ", "Elimina ") + waypoints.get(idx).optString("name") + "?")
                    .setPositiveButton(t("Delete", "حذف", "Elimina"), (d, x) -> {
                        waypoints.remove(idx); saveData(); refreshAll(); })
                    .setNegativeButton(t("Cancel", "لغو", "Annulla"), null).show();
                return true;
            });
            wpList.addView(btn);
        }
    }

    // ---------- area (polygon) mode ----------
    private double[][] utmPoints(List<Location> pts) {
        double[][] out = new double[pts.size()][2];
        for (int i = 0; i < pts.size(); i++) {
            double[] u = latLonToUtm(pts.get(i).getLatitude(), pts.get(i).getLongitude());
            out[i][0] = u[1]; out[i][1] = u[2];
        }
        return out;
    }
    private double[][] utmPointsJson(JSONArray pts) {
        if (pts == null) return new double[0][2];
        double[][] out = new double[pts.length()][2];
        for (int i = 0; i < pts.length(); i++) {
            JSONObject q = pts.optJSONObject(i);
            double[] u = latLonToUtm(q.optDouble("lat"), q.optDouble("lon"));
            out[i][0] = u[1]; out[i][1] = u[2];
        }
        return out;
    }
    private static double polygonArea(double[][] xy) {
        if (xy.length < 3) return 0;
        double sum = 0;
        for (int i = 0; i < xy.length; i++) {
            int j = (i + 1) % xy.length;
            sum += xy[i][0] * xy[j][1] - xy[j][0] * xy[i][1];
        }
        return Math.abs(sum) / 2.0;
    }
    private static double polygonPerimeter(double[][] xy) {
        if (xy.length < 2) return 0;
        double per = 0;
        for (int i = 0; i < xy.length; i++) {
            int j = (i + 1) % xy.length;
            per += Math.hypot(xy[j][0] - xy[i][0], xy[j][1] - xy[i][1]);
        }
        return per;
    }
    private String fmtArea(double m2) {
        return String.format(Locale.US, "%.0f m²  (%.3f ha)", m2, m2 / 10000.0);
    }
    private long areaElapsedMs() {
        if (!areaRecording) return 0;
        long now = areaPaused ? areaPausedAt : System.currentTimeMillis();
        return Math.max(0, now - areaStart - areaPausedTotal);
    }
    private void toggleArea() {
        if (!areaRecording) {
            if (lastLoc == null) { toast(t("No GPS fix yet", "هنوز موقعیت GPS نیست", "Nessun fix GPS")); return; }
            if (lastLoc.hasAccuracy() && lastLoc.getAccuracy() > 30) {
                new AlertDialog.Builder(this)
                    .setMessage(t("Accuracy is ±" + Math.round(lastLoc.getAccuracy()) + " m (poor). Area boundary will be rough. Start anyway?",
                        "دقت ±" + Math.round(lastLoc.getAccuracy()) + " متر است (ضعیف). مرز محدوده تقریبی می‌شود. شروع شود؟",
                        "Precisione ±" + Math.round(lastLoc.getAccuracy()) + " m (scarsa). Il confine sarà approssimativo. Avviare comunque?"))
                    .setPositiveButton(t("Start", "شروع", "Avvia"), (d, w) -> startArea())
                    .setNegativeButton(t("Cancel", "لغو", "Annulla"), null).show();
            } else startArea();
        } else finishAreaDialog();
    }
    private void startArea() {
        areaRecording = true; areaPaused = false; areaPts.clear();
        areaWalkDist = 0; areaPausedTotal = 0;
        areaStart = System.currentTimeMillis();
        if (lastLoc != null) areaPts.add(new Location(lastLoc));
        toast(t("Area started — walk the boundary, then Finish & Close",
                "محدوده شروع شد — دور مرز راه بروید، بعد «پایان و بستن»",
                "Area avviata — percorri il confine, poi Chiudi"));
        handler.postDelayed(areaTicker, 1000);
        refreshArea();
    }
    private final Runnable areaTicker = new Runnable() {
        @Override public void run() {
            if (areaRecording) { refreshArea(); handler.postDelayed(this, 1000); }
        }
    };
    private void pauseArea() {
        if (!areaRecording) return;
        if (!areaPaused) { areaPaused = true; areaPausedAt = System.currentTimeMillis(); }
        else { areaPausedTotal += System.currentTimeMillis() - areaPausedAt; areaPaused = false; }
        refreshArea();
    }
    private void cancelArea() {
        new AlertDialog.Builder(this)
            .setMessage(t("Cancel this area without saving?", "این محدوده بدون ذخیره لغو شود؟", "Annullare senza salvare?"))
            .setPositiveButton(t("Cancel area", "لغو محدوده", "Annulla area"), (d, w) -> {
                areaRecording = false; areaPaused = false; areaPts.clear(); refreshArea(); })
            .setNegativeButton(t("Keep walking", "ادامه", "Continua"), null).show();
    }
    private void finishAreaDialog() {
        if (areaPts.size() < 3) {
            toast(t("Walk at least 3 boundary points first", "اول دست‌کم ۳ نقطهٔ مرزی راه بروید", "Percorri almeno 3 punti di confine"));
            return;
        }
        final String defName = String.format(Locale.US, "Area%03d", areas.size() + 1);
        final EditText input = new EditText(this);
        input.setText(defName); input.setInputType(InputType.TYPE_CLASS_TEXT);
        double[][] xy = utmPoints(areaPts);
        new AlertDialog.Builder(this)
            .setTitle(t("Finish & close area", "پایان و بستن محدوده", "Chiudi area"))
            .setMessage(fmtArea(polygonArea(xy)) + "\n"
                + t("Perimeter ", "محیط ", "Perimetro ") + String.format(Locale.US, "%.0f m", polygonPerimeter(xy)))
            .setView(input)
            .setPositiveButton(t("Save area", "ذخیرهٔ محدوده", "Salva area"), (d, w) -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) name = defName;
                saveArea(name);
            })
            .setNegativeButton(t("Keep walking", "ادامهٔ راه", "Continua"), null).show();
    }
    private void saveArea(String name) {
        try {
            double[][] xy = utmPoints(areaPts);
            JSONObject a = new JSONObject();
            a.put("name", name);
            a.put("start", areaStart);
            a.put("duration", areaElapsedMs());
            a.put("area_m2", polygonArea(xy));
            a.put("perimeter_m", polygonPerimeter(xy));
            a.put("walk_m", areaWalkDist);
            JSONArray pts = new JSONArray();
            for (Location l : areaPts) {
                JSONObject q = new JSONObject();
                q.put("lat", l.getLatitude()); q.put("lon", l.getLongitude());
                q.put("alt", l.hasAltitude() ? l.getAltitude() : 0);
                q.put("acc", l.hasAccuracy() ? l.getAccuracy() : 0);
                q.put("time", l.getTime());
                pts.put(q);
            }
            a.put("pts", pts);
            areas.add(a);
            areaRecording = false; areaPaused = false; areaPts.clear();
            saveData(); refreshAll();
            toast("✓ " + name + "  " + fmtArea(a.optDouble("area_m2")));
            showAreaMap(areas.size() - 1);
        } catch (Exception e) { toast("Error: " + e.getMessage()); }
    }
    private void refreshArea() {
        if (btnArea == null) return;
        btnArea.setText(areaRecording
            ? t("🏁 Finish & close area", "🏁 پایان و بستن محدوده", "🏁 Chiudi area")
            : t("⬠ Start area (walk boundary)", "⬠ شروع محدوده (راه رفتن دور مرز)", "⬠ Avvia area (percorri confine)"));
        btnAreaPause.setVisibility(areaRecording ? View.VISIBLE : View.GONE);
        btnAreaCancel.setVisibility(areaRecording ? View.VISIBLE : View.GONE);
        btnAreaPause.setText(areaPaused
            ? t("▶ Resume area", "▶ ادامهٔ محدوده", "▶ Riprendi area")
            : t("⏸ Pause area", "⏸ توقف موقت محدوده", "⏸ Pausa area"));
        if (liveMap != null) {
            liveMap.setVisibility(areaRecording ? View.VISIBLE : View.GONE);
            liveMap.area = null; liveMap.livePts = areaPts; liveMap.invalidate();
        }
        if (areaRecording) {
            double[][] xy = utmPoints(areaPts);
            long sec = areaElapsedMs() / 1000;
            tvArea.setText(String.format(Locale.US, "⬠ %d pts, %.0f m, %d:%02d%s\n", areaPts.size(), areaWalkDist, sec / 60, sec % 60,
                    areaPaused ? " ⏸" : "")
                + t("Area so far: ", "مساحت تا اینجا: ", "Area finora: ") + fmtArea(polygonArea(xy)) + "\n"
                + t("Perimeter (closed): ", "محیط (بسته): ", "Perimetro (chiuso): ")
                + String.format(Locale.US, "%.0f m", polygonPerimeter(xy)));
        } else {
            tvArea.setText(t("Saved areas: ", "محدوده‌های ذخیره‌شده: ", "Aree salvate: ") + areas.size());
        }
    }
    private void refreshAreaList() {
        if (areaList == null) return;
        areaList.removeAllViews();
        SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        for (int i = 0; i < areas.size(); i++) {
            final int idx = i;
            JSONObject a = areas.get(i);
            String label = "⬠ " + a.optString("name") + "  " + fmtArea(a.optDouble("area_m2"))
                + "  " + String.format(Locale.US, "%.0f m", a.optDouble("perimeter_m"))
                + "  " + df.format(new Date(a.optLong("start")));
            Button btn = bigBtn(label, Color.rgb(255, 213, 79), Color.rgb(245, 166, 35), Color.rgb(191, 110, 0));
            btn.setAutoSizeTextTypeUniformWithConfiguration(12, 16, 1, TypedValue.COMPLEX_UNIT_SP);
            btn.getLayoutParams().height = dp(60);
            btn.setOnClickListener(v -> showAreaMap(idx));
            btn.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                    .setMessage(t("Delete ", "حذف ", "Elimina ") + areas.get(idx).optString("name") + "?")
                    .setPositiveButton(t("Delete", "حذف", "Elimina"), (d, x) -> {
                        areas.remove(idx); saveData(); refreshAll(); })
                    .setNegativeButton(t("Cancel", "لغو", "Annulla"), null).show();
                return true;
            });
            areaList.addView(btn);
        }
    }
    private void showAreaMap(int idx) {
        if (idx < 0 || idx >= areas.size()) return;
        JSONObject a = areas.get(idx);
        MapView mv = new MapView(this);
        mv.area = a;
        mv.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(520)));
        new AlertDialog.Builder(this)
            .setTitle(a.optString("name"))
            .setView(mv)
            .setPositiveButton(t("⬆ Save map PNG", "⬆ ذخیرهٔ نقشه PNG", "⬆ Salva mappa PNG"), (d, w) -> exportAreaPng(a))
            .setNegativeButton(t("Close", "بستن", "Chiudi"), null).show();
    }
    private void exportAreaPng(JSONObject a) {
        try {
            Bitmap bmp = Bitmap.createBitmap(1600, 2000, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            drawMap(c, 1600, 2000, a, null);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 100, bos);
            pendingPng = bos.toByteArray(); pendingExport = null;
            String safe = a.optString("name", "area").replaceAll("[^A-Za-z0-9._-]", "_");
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/png");
            i.putExtra(Intent.EXTRA_TITLE, "ForestGPS-" + safe + "-map.png");
            startActivityForResult(i, REQ_CREATE);
        } catch (Exception e) { toast("Error: " + e.getMessage()); }
    }

    // Topographic-style boundary map: UTM grid + labels, north arrow, scale bar,
    // polygon, start marker, waypoints. Drawn from the walked boundary only —
    // not an official topographic survey, no internet tiles.
    private void drawMap(Canvas c, int W, int H, JSONObject area, List<Location> live) {
        double[][] xy;
        String name, sub;
        if (area != null) {
            xy = utmPointsJson(area.optJSONArray("pts"));
            name = area.optString("name", "Area");
            sub = fmtArea(area.optDouble("area_m2")) + "   "
                + t("Perimeter ", "محیط ", "Perimetro ") + String.format(Locale.US, "%.0f m", area.optDouble("perimeter_m"))
                + "   " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(area.optLong("start")));
        } else {
            xy = utmPoints(live == null ? new ArrayList<Location>() : live);
            name = t("Area recording…", "در حال ثبت محدوده…", "Registrazione area…");
            sub = fmtArea(polygonArea(xy));
        }
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.rgb(250, 248, 238)); c.drawRect(0, 0, W, H, paint);
        float u = W / 800f;
        paint.setColor(Color.rgb(27, 77, 46)); paint.setTextSize(44 * u); paint.setFakeBoldText(true);
        c.drawText("🌲 ForestGPS — " + name, 36 * u, 62 * u, paint);
        paint.setFakeBoldText(false); paint.setTextSize(28 * u); paint.setColor(Color.rgb(60, 60, 60));
        c.drawText(sub, 36 * u, 104 * u, paint);
        paint.setTextSize(22 * u); paint.setColor(Color.rgb(120, 120, 120));
        c.drawText(t("Walked boundary map with UTM grid — not an official topographic survey",
                     "نقشهٔ مرز راه‌رفته با شبکهٔ UTM — نقشه‌برداری رسمی توپوگرافی نیست",
                     "Mappa del confine percorso con griglia UTM — non è un rilievo topografico ufficiale"),
                   36 * u, 138 * u, paint);
        float left = 90 * u, top = 170 * u, right = W - 40 * u, bottom = H - 130 * u;
        if (xy.length == 0) {
            paint.setColor(Color.rgb(120,120,120)); paint.setTextSize(30 * u);
            c.drawText(t("Waiting for GPS points…", "منتظر نقطه‌های GPS…", "Attesa punti GPS…"), left, top + 60 * u, paint);
            return;
        }
        double minX = xy[0][0], maxX = xy[0][0], minY = xy[0][1], maxY = xy[0][1];
        for (double[] q : xy) { minX = Math.min(minX, q[0]); maxX = Math.max(maxX, q[0]); minY = Math.min(minY, q[1]); maxY = Math.max(maxY, q[1]); }
        double spanX = Math.max(20, maxX - minX), spanY = Math.max(20, maxY - minY);
        double pad = 0.12 * Math.max(spanX, spanY);
        minX -= pad; maxX += pad; minY -= pad; maxY += pad;
        double scale = Math.min((right - left) / (maxX - minX), (bottom - top) / (maxY - minY));
        double offX = left + ((right - left) - (maxX - minX) * scale) / 2;
        double offY = top + ((bottom - top) - (maxY - minY) * scale) / 2;
        double[] steps = {5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000};
        double step = 1000;
        for (double st : steps) if (st * scale >= 90 * u) { step = st; break; }
        paint.setStrokeWidth(1.2f * u); paint.setTextSize(20 * u);
        for (double gx = Math.ceil(minX / step) * step; gx <= maxX; gx += step) {
            float px = (float) (offX + (gx - minX) * scale);
            paint.setColor(Color.rgb(190, 210, 220));
            c.drawLine(px, top, px, bottom, paint);
            paint.setColor(Color.rgb(90, 110, 120));
            c.save(); c.rotate(-90, px, bottom + 8 * u);
            c.drawText(String.format(Locale.US, "X %.0f", gx), px, bottom + 8 * u, paint); c.restore();
        }
        for (double gy = Math.ceil(minY / step) * step; gy <= maxY; gy += step) {
            float py = (float) (offY + (maxY - gy) * scale);
            paint.setColor(Color.rgb(190, 210, 220));
            c.drawLine(left, py, right, py, paint);
            paint.setColor(Color.rgb(90, 110, 120));
            c.drawText(String.format(Locale.US, "%.0f", gy), 6 * u, py, paint);
        }
        paint.setColor(Color.rgb(90, 110, 120)); paint.setTextSize(20 * u);
        c.drawText("Y", 6 * u, top - 8 * u, paint);
        Path path = new Path();
        for (int i = 0; i < xy.length; i++) {
            float px = (float) (offX + (xy[i][0] - minX) * scale);
            float py = (float) (offY + (maxY - xy[i][1]) * scale);
            if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
        }
        path.close();
        paint.setStyle(Paint.Style.FILL); paint.setColor(Color.argb(70, 76, 175, 80));
        c.drawPath(path, paint);
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(5 * u); paint.setColor(Color.rgb(245, 124, 0));
        c.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(230, 81, 0));
        for (double[] q : xy) {
            float px = (float) (offX + (q[0] - minX) * scale);
            float py = (float) (offY + (maxY - q[1]) * scale);
            c.drawCircle(px, py, 4 * u, paint);
        }
        float sx = (float) (offX + (xy[0][0] - minX) * scale);
        float sy = (float) (offY + (maxY - xy[0][1]) * scale);
        paint.setColor(Color.rgb(46, 184, 74)); c.drawCircle(sx, sy, 13 * u, paint);
        paint.setColor(Color.WHITE); paint.setTextSize(24 * u); paint.setFakeBoldText(true);
        c.drawText("S", sx - 8 * u, sy + 8 * u, paint); paint.setFakeBoldText(false);
        paint.setTextSize(22 * u);
        for (JSONObject w : waypoints) {
            double wx = w.optDouble("x"), wy = w.optDouble("y");
            if (wx < minX || wx > maxX || wy < minY || wy > maxY) continue;
            float px = (float) (offX + (wx - minX) * scale);
            float py = (float) (offY + (maxY - wy) * scale);
            paint.setColor(Color.rgb(198, 40, 40)); c.drawCircle(px, py, 8 * u, paint);
            paint.setColor(Color.rgb(60, 60, 60));
            c.drawText(w.optString("name"), px + 12 * u, py, paint);
        }
        float nx = right - 40 * u, ny = top + 70 * u;
        Path arrow = new Path();
        arrow.moveTo(nx, ny - 55 * u); arrow.lineTo(nx - 18 * u, ny + 25 * u);
        arrow.lineTo(nx, ny + 8 * u); arrow.lineTo(nx + 18 * u, ny + 25 * u); arrow.close();
        paint.setColor(Color.rgb(27, 77, 46)); c.drawPath(arrow, paint);
        paint.setTextSize(30 * u); paint.setFakeBoldText(true);
        c.drawText("N", nx - 11 * u, ny - 66 * u, paint); paint.setFakeBoldText(false);
        float barW = (float) (step * scale);
        float bx = left, by = H - 55 * u;
        paint.setColor(Color.BLACK); c.drawRect(bx, by, bx + barW / 2, by + 12 * u, paint);
        paint.setColor(Color.WHITE); c.drawRect(bx + barW / 2, by, bx + barW, by + 12 * u, paint);
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(2 * u); paint.setColor(Color.BLACK);
        c.drawRect(bx, by, bx + barW, by + 12 * u, paint); paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(22 * u);
        c.drawText("0", bx, by - 8 * u, paint);
        c.drawText(String.format(Locale.US, "%.0f m", step), bx + barW - 30 * u, by - 8 * u, paint);
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(3 * u); paint.setColor(Color.rgb(27, 77, 46));
        c.drawRect(left, top, right, bottom, paint); paint.setStyle(Paint.Style.FILL);
    }
    private class MapView extends View {
        JSONObject area = null;
        List<Location> livePts = null;
        MapView(Context ctx) { super(ctx); }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            drawMap(c, getWidth(), getHeight(), area, livePts);
        }
    }

    // ---------- actions ----------
    private void saveWaypointDialog(Location averaged) {
        Location loc = averaged != null ? averaged : lastLoc;
        if (loc == null) { toast(t("No GPS fix yet", "هنوز موقعیت GPS نیست", "Nessun fix GPS")); return; }
        final String defName = String.format(Locale.US, "WP%03d", waypoints.size() + 1);
        final EditText input = new EditText(this);
        input.setText(defName);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        final String[] types = {"Tree", "Plot", "Water", "Camp", "Hazard", "Other"};
        final String[] typesFa = {"درخت", "پلات", "آب/چشمه", "کمپ", "خطر", "دیگر"};
        final int[] chosen = {0};
        new AlertDialog.Builder(this)
            .setTitle(t("Save waypoint", "ثبت نقطه", "Salva punto"))
            .setView(input)
            .setSingleChoiceItems(lang.equals("fa") ? typesFa : types, 0, (d, w) -> chosen[0] = w)
            .setPositiveButton(t("Save", "ثبت", "Salva"), (d, w) -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) name = defName;
                addWaypoint(name, types[chosen[0]], loc);
            })
            .setNegativeButton(t("Cancel", "لغو", "Annulla"), null).show();
    }

    private void addWaypoint(String name, String type, Location loc) {
        try {
            double[] utm = latLonToUtm(loc.getLatitude(), loc.getLongitude());
            JSONObject w = new JSONObject();
            w.put("name", name); w.put("type", type);
            w.put("lat", loc.getLatitude()); w.put("lon", loc.getLongitude());
            w.put("zone", (int) utm[0]); w.put("x", utm[1]); w.put("y", utm[2]);
            w.put("alt", loc.hasAltitude() ? loc.getAltitude() : 0);
            w.put("acc", loc.hasAccuracy() ? loc.getAccuracy() : 0);
            w.put("time", loc.getTime());
            waypoints.add(w);
            saveData(); refreshAll();
            toast("✓ " + name);
        } catch (Exception e) { toast("Error: " + e.getMessage()); }
    }

    private void toggleAverage() {
        if (!averaging) {
            if (lastLoc == null) { toast(t("No GPS fix yet", "هنوز موقعیت GPS نیست", "Nessun fix GPS")); return; }
            averaging = true; avgPts.clear(); avgStart = System.currentTimeMillis();
            toast(t("Stand still 30 seconds…", "۳۰ ثانیه ثابت بایستید…", "Stai fermo 30 secondi…"));
            handler.postDelayed(this::finishAverage, 30000);
            refreshDetail();
        } else finishAverage();
    }

    private void finishAverage() {
        if (!averaging) return;
        averaging = false;
        if (avgPts.isEmpty()) { toast(t("No fixes collected", "موقعیتی جمع نشد", "Nessun fix")); refreshDetail(); return; }
        double lat = 0, lon = 0, alt = 0, wsum = 0;
        for (Location l : avgPts) {
            double w = 1.0 / Math.max(1, l.hasAccuracy() ? l.getAccuracy() : 10);
            lat += l.getLatitude() * w; lon += l.getLongitude() * w;
            alt += (l.hasAltitude() ? l.getAltitude() : 0) * w; wsum += w;
        }
        Location avg = new Location("avg");
        avg.setLatitude(lat / wsum); avg.setLongitude(lon / wsum); avg.setAltitude(alt / wsum);
        avg.setAccuracy((float) (avgPts.size() / wsum / Math.sqrt(avgPts.size())));
        avg.setTime(System.currentTimeMillis());
        refreshDetail();
        saveWaypointDialog(avg);
    }

    private void toggleTrack() {
        if (!recording) {
            recording = true; trackPts.clear(); trackDist = 0;
            trackStart = System.currentTimeMillis();
            if (lastLoc != null) trackPts.add(new Location(lastLoc));
            toast(t("Track recording started", "ثبت مسیر شروع شد", "Registrazione traccia avviata"));
        } else {
            recording = false;
            if (trackPts.size() >= 2) {
                final String defTrack = "Track " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(trackStart));
                final EditText tInput = new EditText(this);
                tInput.setText(defTrack); tInput.setInputType(InputType.TYPE_CLASS_TEXT);
                new AlertDialog.Builder(this)
                    .setTitle(t("Save track", "ذخیرهٔ مسیر", "Salva traccia"))
                    .setView(tInput)
                    .setPositiveButton(t("Save", "ثبت", "Salva"), (d, w) -> {
                        String nm = tInput.getText().toString().trim();
                        saveTrack(nm.isEmpty() ? defTrack : nm);
                    })
                    .setNegativeButton(t("Cancel", "لغو", "Annulla"), null).show();
                if (false) {
                try {
                    JSONObject tr = new JSONObject();
                    tr.put("name", defTrack);
                    tr.put("start", trackStart); tr.put("dist", trackDist);
                    JSONArray pts = new JSONArray();
                    for (Location l : trackPts) {
                        JSONObject p = new JSONObject();
                        p.put("lat", l.getLatitude()); p.put("lon", l.getLongitude());
                        p.put("alt", l.hasAltitude() ? l.getAltitude() : 0);
                        p.put("time", l.getTime());
                        pts.put(p);
                    }
                    tr.put("pts", pts);
                    tracks.add(tr); saveData();
                    toast(t("Track saved ✓", "مسیر ذخیره شد ✓", "Traccia salvata ✓"));
                } catch (Exception e) { toast("Error: " + e.getMessage()); }
                }
            } else toast(t("Track too short, not saved", "مسیر کوتاه بود، ذخیره نشد", "Traccia troppo corta"));
        }
        refreshTrack();
    }

    private void saveTrack(String name) {
        try {
            JSONObject tr = new JSONObject();
            tr.put("name", name);
            tr.put("start", trackStart); tr.put("dist", trackDist);
            JSONArray pts = new JSONArray();
            for (Location l : trackPts) {
                JSONObject q = new JSONObject();
                q.put("lat", l.getLatitude()); q.put("lon", l.getLongitude());
                q.put("alt", l.hasAltitude() ? l.getAltitude() : 0);
                q.put("time", l.getTime());
                pts.put(q);
            }
            tr.put("pts", pts);
            tracks.add(tr); saveData(); refreshTrack();
            toast("✓ " + name);
        } catch (Exception e) { toast("Error: " + e.getMessage()); }
    }

    // ---------- export ----------
    private void exportDialog() {
        if (waypoints.isEmpty() && tracks.isEmpty() && areas.isEmpty()) {
            toast(t("Nothing to export yet", "هنوز چیزی برای خروجی نیست", "Nulla da esportare")); return;
        }
        String[] opts = {"GPX (waypoints + tracks + areas)", "CSV (waypoints + areas, UTM)"};
        new AlertDialog.Builder(this)
            .setTitle(t("Export", "خروجی", "Esporta"))
            .setItems(opts, (d, w) -> {
                if (w == 0) { pendingExport = buildGpx(); pendingExportName = "forestgps.gpx"; }
                else { pendingExport = buildCsv(); pendingExportName = "forestgps-waypoints.csv"; }
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("application/octet-stream");
                i.putExtra(Intent.EXTRA_TITLE, pendingExportName);
                startActivityForResult(i, REQ_CREATE);
            }).show();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CREATE && res == RESULT_OK && data != null && (pendingExport != null || pendingPng != null)) {
            try {
                Uri uri = data.getData();
                OutputStream os = getContentResolver().openOutputStream(uri);
                os.write(pendingPng != null ? pendingPng : pendingExport.getBytes(StandardCharsets.UTF_8));
                os.close();
                toast(t("Exported ✓", "خروجی ذخیره شد ✓", "Esportato ✓"));
            } catch (Exception e) { toast("Error: " + e.getMessage()); }
        }
        pendingExport = null; pendingPng = null;
    }

    private String isoTime(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }
    private String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private String buildGpx() {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"ForestGPS\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
        for (JSONObject w : waypoints) {
            sb.append(String.format(Locale.US,
                "<wpt lat=\"%.7f\" lon=\"%.7f\"><ele>%.1f</ele><time>%s</time><name>%s</name><desc>%s UTM %d X %.1f Y %.1f acc %.0f m</desc></wpt>\n",
                w.optDouble("lat"), w.optDouble("lon"), w.optDouble("alt"), isoTime(w.optLong("time")),
                esc(w.optString("name")), esc(w.optString("type")), w.optInt("zone"),
                w.optDouble("x"), w.optDouble("y"), w.optDouble("acc")));
        }
        for (JSONObject tr : tracks) {
            sb.append("<trk><name>").append(esc(tr.optString("name"))).append("</name><trkseg>\n");
            JSONArray pts = tr.optJSONArray("pts");
            if (pts != null) for (int i = 0; i < pts.length(); i++) {
                JSONObject p = pts.optJSONObject(i);
                sb.append(String.format(Locale.US,
                    "<trkpt lat=\"%.7f\" lon=\"%.7f\"><ele>%.1f</ele><time>%s</time></trkpt>\n",
                    p.optDouble("lat"), p.optDouble("lon"), p.optDouble("alt"), isoTime(p.optLong("time"))));
            }
            sb.append("</trkseg></trk>\n");
        }
        for (JSONObject a : areas) {
            sb.append("<trk><name>").append(esc(a.optString("name"))).append("</name><desc>")
              .append(String.format(Locale.US, "Area %.0f m2 (%.3f ha), perimeter %.0f m",
                  a.optDouble("area_m2"), a.optDouble("area_m2") / 10000.0, a.optDouble("perimeter_m")))
              .append("</desc><trkseg>\n");
            JSONArray pts = a.optJSONArray("pts");
            if (pts != null && pts.length() > 0) {
                for (int i = 0; i <= pts.length(); i++) {
                    JSONObject q = pts.optJSONObject(i % pts.length());
                    sb.append(String.format(Locale.US,
                        "<trkpt lat=\"%.7f\" lon=\"%.7f\"><ele>%.1f</ele><time>%s</time></trkpt>\n",
                        q.optDouble("lat"), q.optDouble("lon"), q.optDouble("alt"), isoTime(q.optLong("time"))));
                }
            }
            sb.append("</trkseg></trk>\n");
        }
        sb.append("</gpx>\n");
        return sb.toString();
    }

    private String buildCsv() {
        StringBuilder sb = new StringBuilder("name,type,lat,lon,utm_zone,utm_x,utm_y,alt_m,accuracy_m,time_iso\n");
        for (JSONObject w : waypoints) {
            sb.append(String.format(Locale.US, "\"%s\",\"%s\",%.7f,%.7f,%d,%.1f,%.1f,%.1f,%.0f,%s\n",
                w.optString("name").replace("\"", "'"), w.optString("type"),
                w.optDouble("lat"), w.optDouble("lon"), w.optInt("zone"),
                w.optDouble("x"), w.optDouble("y"), w.optDouble("alt"), w.optDouble("acc"),
                isoTime(w.optLong("time"))));
        }
        sb.append("\narea_name,area_m2,area_ha,perimeter_m,points,date_iso\n");
        for (JSONObject a : areas) {
            JSONArray pts = a.optJSONArray("pts");
            sb.append(String.format(Locale.US, "\"%s\",%.1f,%.4f,%.1f,%d,%s\n",
                a.optString("name").replace("\"", "'"), a.optDouble("area_m2"),
                a.optDouble("area_m2") / 10000.0, a.optDouble("perimeter_m"),
                pts == null ? 0 : pts.length(), isoTime(a.optLong("start"))));
        }
        return sb.toString();
    }

    // ---------- storage ----------
    private File dataFile() { return new File(getFilesDir(), "forestgps-data.json"); }
    private void loadData(SharedPreferences prefs) {
        try {
            String json = null;
            File f = dataFile();
            if (f.exists()) {
                FileInputStream in = new FileInputStream(f);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                json = bos.toString("UTF-8");
            }
            if (json != null && !json.isEmpty()) {
                JSONObject root = new JSONObject(json);
                JSONArray a = root.optJSONArray("waypoints");
                if (a != null) for (int i = 0; i < a.length(); i++) waypoints.add(a.getJSONObject(i));
                JSONArray b = root.optJSONArray("tracks");
                if (b != null) for (int i = 0; i < b.length(); i++) tracks.add(b.getJSONObject(i));
                JSONArray c = root.optJSONArray("areas");
                if (c != null) for (int i = 0; i < c.length(); i++) areas.add(c.getJSONObject(i));
            } else {
                // migrate v1.2 SharedPreferences data (waypoints + tracks), lose nothing
                JSONArray a = new JSONArray(prefs.getString("waypoints", "[]"));
                for (int i = 0; i < a.length(); i++) waypoints.add(a.getJSONObject(i));
                JSONArray b = new JSONArray(prefs.getString("tracks", "[]"));
                for (int i = 0; i < b.length(); i++) tracks.add(b.getJSONObject(i));
                saveData();
            }
        } catch (Exception ignored) {}
    }
    private void saveData() {
        try {
            JSONObject root = new JSONObject();
            JSONArray a = new JSONArray(); for (JSONObject w : waypoints) a.put(w);
            JSONArray b = new JSONArray(); for (JSONObject t : tracks) b.put(t);
            JSONArray c = new JSONArray(); for (JSONObject ar : areas) c.put(ar);
            root.put("waypoints", a); root.put("tracks", b); root.put("areas", c);
            FileOutputStream out = new FileOutputStream(dataFile());
            out.write(root.toString().getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Exception ignored) {}
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
