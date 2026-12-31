package org.pooyansobhani.forestgps;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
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
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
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
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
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
    private OfflineMapView offlineMap;
    private TextView tvMapStatus;
    private Button btnMapRome, btnMapHere, btnMapDelete, btnMapFollow, btnMapCancel;
    private Button btnTopoToggle, btnTopoRome, btnTopoHere, btnTopoDelete;
    private TextView tvTopoStatus;
    private boolean topoOn = true;
    private final Map<String, Bitmap> topoCache = new HashMap<>();
    private String demElevKey = null; private float[] demElev = null;
    private volatile boolean mapDownloading = false, mapCancel = false;
    private double mapCenterLat = 41.9028, mapCenterLon = 12.4964, mapZoom = 14;
    private boolean mapFollow = true;
    private final Map<String, List<VLayer>> tileCache = new HashMap<>();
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
        topoOn = prefs.getBoolean("topoOn", true);
        deleteRec(new File(getFilesDir(), "tiles")); // v2.1: purge v2 raster cache incl. blocked 403 tiles; user data untouched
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
                    "ForestGPS needs your precise location to show UTM coordinates, save waypoints and guide you with GoTo. GPS works fully offline. Internet is used only when you download a map; your location is never sent anywhere.",
                    "ForestGPS برای نمایش مختصات UTM، ثبت نقطه و راهنمایی GoTo به موقعیت دقیق شما نیاز دارد. GPS کاملاً آفلاین کار می‌کند. اینترنت فقط هنگام دانلود نقشه استفاده می‌شود؛ موقعیت شما هرگز به جایی فرستاده نمی‌شود.",
                    "ForestGPS ha bisogno della posizione precisa per mostrare le coordinate UTM, salvare punti e guidarti con GoTo. Il GPS funziona completamente offline. Internet serve solo per scaricare una mappa; la tua posizione non viene mai inviata."))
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

        // ---------- offline map (v2) ----------
        root.addView(tv(t("🗺 Offline map", "🗺 نقشهٔ آفلاین", "🗺 Mappa offline"), 24, Color.WHITE, true));
        root.addView(tv(t("Download a map while you have internet. Then it works in the forest with no internet. Internet is used only for the download.",
                          "وقتی اینترنت دارید نقشه را دانلود کنید. بعد در جنگل بدون اینترنت کار می‌کند. اینترنت فقط برای دانلود است.",
                          "Scarica una mappa quando hai internet. Poi funziona nel bosco senza internet. Internet serve solo per scaricare."),
                        15, Color.rgb(190, 235, 198), false));
        offlineMap = new OfflineMapView(this);
        LinearLayout.LayoutParams omp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(430));
        omp.setMargins(dp(14), dp(6), dp(14), dp(6));
        offlineMap.setLayoutParams(omp);
        root.addView(offlineMap);
        LinearLayout mapRow = new LinearLayout(this);
        mapRow.setOrientation(LinearLayout.HORIZONTAL);
        btnMapFollow = bigBtn(t("◎ Follow me", "◎ دنبالم بیا", "◎ Seguimi"), Color.rgb(79,195,247), Color.rgb(30,136,229), Color.rgb(13,84,168));
        btnMapFollow.setLayoutParams(new LinearLayout.LayoutParams(0, dp(64), 2f));
        btnMapFollow.setOnClickListener(v -> { mapFollow = true; if (lastLoc != null) { mapCenterLat = lastLoc.getLatitude(); mapCenterLon = lastLoc.getLongitude(); } offlineMap.invalidate(); toast(t("Map follows you", "نقشه دنبالتان می‌آید", "La mappa ti segue")); });
        mapRow.addView(btnMapFollow);
        Button btnZoomIn = bigBtn("+", Color.rgb(139,224,74), Color.rgb(46,184,74), Color.rgb(27,122,46));
        btnZoomIn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(64), 1f));
        btnZoomIn.setOnClickListener(v -> { mapZoom = Math.min(17, mapZoom + 1); offlineMap.invalidate(); });
        mapRow.addView(btnZoomIn);
        Button btnZoomOut = bigBtn("−", Color.rgb(255,171,145), Color.rgb(240,98,60), Color.rgb(180,55,25));
        btnZoomOut.setLayoutParams(new LinearLayout.LayoutParams(0, dp(64), 1f));
        btnZoomOut.setOnClickListener(v -> { mapZoom = Math.max(12, mapZoom - 1); offlineMap.invalidate(); });
        mapRow.addView(btnZoomOut);
        root.addView(mapRow);
        // ---------- topographic layer (v2.2; moved directly under the map in v2.3) ----------
        root.addView(tv(t("⛰ Topographic layer", "⛰ لایهٔ توپوگرافی", "⛰ Livello topografico"), 22, Color.WHITE, true));
        root.addView(tv(t("Contour lines every 10 m (bold every 50 m) with hill shading, drawn on your phone from downloaded elevation data. Works offline.",
                          "خطوط تراز هر ۱۰ متر (پررنگ هر ۵۰ متر) با سایه‌روشن ارتفاع، از دادهٔ ارتفاعی دانلودشده روی گوشی کشیده می‌شود. آفلاین کار می‌کند.",
                          "Curve di livello ogni 10 m (in grassetto ogni 50 m) con ombreggiatura, disegnate sul telefono dai dati di elevazione scaricati. Funziona offline."),
                        15, Color.rgb(190, 235, 198), false));
        btnTopoToggle = bigBtn("", Color.rgb(255,213,79), Color.rgb(245,166,35), Color.rgb(191,110,0));
        btnTopoToggle.setOnClickListener(v -> {
            topoOn = !topoOn;
            getSharedPreferences("forestgps", MODE_PRIVATE).edit().putBoolean("topoOn", topoOn).apply();
            refreshTopoUi(); if (offlineMap != null) offlineMap.invalidate();
        });
        root.addView(btnTopoToggle);
        btnTopoRome = bigBtn(t("⛰⬇ Download TOPO (contour lines) Rome + Prima Porta", "⛰⬇ دانلود توپوگرافی (خطوط تراز) رم + پریما پورتا", "⛰⬇ Scarica TOPOGRAFIA (curve di livello) Roma + Prima Porta"), Color.rgb(255,171,145), Color.rgb(240,98,60), Color.rgb(180,55,25));
        btnTopoRome.setOnClickListener(v -> confirmTopoDownload(
            t("Rome + Prima Porta", "رم + پریما پورتا", "Roma + Prima Porta"), 41.80, 42.06, 12.35, 12.65));
        root.addView(btnTopoRome);
        btnTopoHere = bigBtn(t("⛰⬇ Download TOPO (contour lines) around me", "⛰⬇ دانلود توپوگرافی (خطوط تراز) اطراف من", "⛰⬇ Scarica TOPOGRAFIA (curve di livello) intorno a me"), Color.rgb(206,147,216), Color.rgb(142,36,170), Color.rgb(90,20,120));
        btnTopoHere.setOnClickListener(v -> topoAroundMe());
        root.addView(btnTopoHere);
        btnTopoDelete = bigBtn(t("🗑 Delete topo data", "🗑 حذف دادهٔ توپوگرافی", "🗑 Elimina dati topografici"), Color.rgb(176,190,197), Color.rgb(96,125,139), Color.rgb(55,71,79));
        btnTopoDelete.setOnClickListener(v -> deleteTopoDialog());
        root.addView(btnTopoDelete);
        tvTopoStatus = tv("", 16, Color.rgb(255, 236, 179), false);
        root.addView(tvTopoStatus);
        refreshTopoUi();

        btnMapRome = bigBtn(t("⬇ Download street map Rome + Prima Porta", "⬇ دانلود نقشهٔ خیابان‌ها رم + پریما پورتا", "⬇ Scarica mappa stradale Roma + Prima Porta"), Color.rgb(77,208,225), Color.rgb(0,172,193), Color.rgb(0,110,128));
        btnMapRome.setOnClickListener(v -> confirmDownload(
            t("Rome + Prima Porta", "رم + پریما پورتا", "Roma + Prima Porta"),
            41.80, 42.06, 12.35, 12.65, 12, 14));
        root.addView(btnMapRome);
        btnMapHere = bigBtn(t("⬇ Download map around me", "⬇ دانلود نقشهٔ اطراف من", "⬇ Scarica mappa intorno a me"), Color.rgb(206,147,216), Color.rgb(142,36,170), Color.rgb(90,20,120));
        btnMapHere.setOnClickListener(v -> downloadAroundMeDialog());
        root.addView(btnMapHere);
        btnMapCancel = bigBtn(t("✕ Stop download", "✕ توقف دانلود", "✕ Ferma scaricamento"), Color.rgb(255,138,101), Color.rgb(229,57,53), Color.rgb(160,28,28));
        btnMapCancel.setVisibility(View.GONE);
        btnMapCancel.setOnClickListener(v -> { mapCancel = true; });
        root.addView(btnMapCancel);
        btnMapDelete = bigBtn(t("🗑 Delete downloaded maps", "🗑 حذف نقشه‌های دانلودشده", "🗑 Elimina mappe scaricate"), Color.rgb(176,190,197), Color.rgb(96,125,139), Color.rgb(55,71,79));
        btnMapDelete.setOnClickListener(v -> deleteMapsDialog());
        root.addView(btnMapDelete);
        tvMapStatus = tv("", 16, Color.rgb(255, 236, 179), false);
        root.addView(tvMapStatus);
        refreshMapStatus();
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

        root.addView(tv(t("GPS offline. No account. Your location is never sent anywhere; internet is used only to download maps you choose. Accuracy under forest canopy is typically 3–10 m. Map © OpenStreetMap contributors, OpenFreeMap, © OpenMapTiles. Terrain: Mapzen / AWS Terrain Tiles (SRTM, EU-DEM and other open sources).",
                          "GPS آفلاین. بدون حساب کاربری. موقعیت شما هرگز فرستاده نمی‌شود؛ اینترنت فقط برای دانلود نقشه‌ای است که خودتان انتخاب می‌کنید. دقت زیر تاج جنگل معمولاً ۳ تا ۱۰ متر است. نقشه © مشارکت‌کنندگان OpenStreetMap. ارتفاع: Mapzen / AWS Terrain Tiles.",
                          "GPS offline. Nessun account. La tua posizione non viene mai inviata; internet serve solo per scaricare le mappe che scegli. Precisione sotto la chioma in genere 3–10 m. Mappa © OpenStreetMap contributors, OpenFreeMap, © OpenMapTiles. Terreno: Mapzen / AWS Terrain Tiles (SRTM, EU-DEM e altre fonti aperte)."),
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
        if (mapFollow) { mapCenterLat = loc.getLatitude(); mapCenterLon = loc.getLongitude(); }
        if (offlineMap != null) offlineMap.invalidate();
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
        if (offlineMap != null) offlineMap.invalidate();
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


    // ---------- offline maps (v2.1): OpenFreeMap vector tiles ----------
    // OpenFreeMap terms (openfreemap.org/tos, 2026-12-19) expressly allow
    // user-started offline downloads: <=3000 tiles, <=50 MB, <=4 parallel
    // requests, unique User-Agent. We download sequentially, validate every
    // tile is real vector data before saving, and show attribution.
    // No location is uploaded.
    private File tilesDir() { return new File(getFilesDir(), "vtiles"); }
    private File tileFile(int z, int x, int y) {
        return new File(new File(new File(tilesDir(), String.valueOf(z)), String.valueOf(x)), y + ".pbf");
    }
    private static int tileX(double lon, int z) {
        int n = 1 << z;
        int x = (int) Math.floor((lon + 180.0) / 360.0 * n);
        return Math.max(0, Math.min(n - 1, x));
    }
    private static int tileY(double lat, int z) {
        int n = 1 << z;
        double r = Math.toRadians(Math.max(-85.05, Math.min(85.05, lat)));
        int y = (int) Math.floor((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n);
        return Math.max(0, Math.min(n - 1, y));
    }
    private long dirSize(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long sum = 0; File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) sum += dirSize(k);
        return sum;
    }
    private int dirCount(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return 1;
        int sum = 0; File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) sum += dirCount(k);
        return sum;
    }
    private void refreshMapStatus() {
        if (tvMapStatus == null) return;
        int count = dirCount(tilesDir());
        double mb = dirSize(tilesDir()) / 1048576.0;
        if (count == 0) tvMapStatus.setText(t("No map downloaded yet.",
            "هنوز نقشه‌ای دانلود نشده است.", "Nessuna mappa scaricata."));
        else tvMapStatus.setText(t("Downloaded map: ", "نقشهٔ دانلودشده: ", "Mappa scaricata: ")
            + count + t(" squares, ", " مربع، ", " quadrati, ")
            + String.format(Locale.US, "%.1f MB", mb));
    }
    private int countTiles(double minLat, double maxLat, double minLon, double maxLon, int zMin, int zMax, boolean missingOnly) {
        int total = 0;
        for (int z = zMin; z <= zMax; z++) {
            int x1 = tileX(minLon, z), x2 = tileX(maxLon, z);
            int y1 = tileY(maxLat, z), y2 = tileY(minLat, z);
            if (!missingOnly) total += (x2 - x1 + 1) * (y2 - y1 + 1);
            else for (int x = x1; x <= x2; x++) for (int y = y1; y <= y2; y++)
                if (!tileFile(z, x, y).exists()) total++;
        }
        return total;
    }
    private void downloadAroundMeDialog() {
        if (lastLoc == null) { toast(t("No GPS fix yet — wait for position first",
            "هنوز موقعیت GPS نیست — اول منتظر موقعیت بمانید", "Nessun fix GPS — aspetta la posizione")); return; }
        String[] opts = {
            t("Around me: 3 km, detailed", "اطراف من: ۳ کیلومتر، با جزئیات", "Intorno a me: 3 km, dettagliata"),
            t("Around me: 6 km", "اطراف من: ۶ کیلومتر", "Intorno a me: 6 km"),
            t("Around me: 12 km, wider", "اطراف من: ۱۲ کیلومتر، وسیع‌تر", "Intorno a me: 12 km, più ampia")};
        new AlertDialog.Builder(this)
            .setTitle(t("Download map around me", "دانلود نقشهٔ اطراف من", "Scarica mappa intorno a me"))
            .setItems(opts, (d, w) -> {
                double lat = lastLoc.getLatitude(), lon = lastLoc.getLongitude();
                double km = w == 0 ? 3 : w == 1 ? 6 : 12;
                int zMax = w == 2 ? 13 : 14; // OpenFreeMap data max zoom 14; view overzooms crisply
                double dLat = km / 111.32;
                double dLon = km / (111.32 * Math.max(0.2, Math.cos(Math.toRadians(lat))));
                confirmDownload(opts[w], lat - dLat, lat + dLat, lon - dLon, lon + dLon, 12, zMax);
            }).show();
    }
    private void confirmDownload(String name, double minLat, double maxLat, double minLon, double maxLon, int zMin, int zMax) {
        if (mapDownloading) { toast(t("Download already running", "دانلود در حال انجام است", "Scaricamento in corso")); return; }
        int missing = countTiles(minLat, maxLat, minLon, maxLon, zMin, zMax, true);
        if (missing > 3000) { toast(t("Area too large for one download (max 3000 squares)",
            "محدوده برای یک دانلود بزرگ است (حداکثر ۳۰۰۰ مربع)", "Area troppo grande (max 3000 quadrati)")); return; }
        if (missing == 0) {
            if (topoMissing(41.80, 42.06, 12.35, 12.65) > 0) {
                new AlertDialog.Builder(this)
                    .setTitle(t("Street map already downloaded ✓", "نقشهٔ خیابان‌ها قبلاً دانلود شده است ✓", "Mappa stradale già scaricata ✓"))
                    .setMessage(t("But the TOPO (contour lines) is separate and not downloaded yet, so no contour lines are shown. Download it now, or tap the orange ⛰ button under the map.",
                        "اما توپوگرافی (خطوط تراز) جداست و هنوز دانلود نشده است، برای همین خط ترازی دیده نمی‌شود. همین حالا دانلودش کنید، یا دکمهٔ نارنجی ⛰ زیر نقشه را بزنید.",
                        "Ma la TOPOGRAFIA (curve di livello) è separata e non è ancora scaricata, quindi non si vedono curve. Scaricala ora, o tocca il pulsante arancione ⛰ sotto la mappa."))
                    .setPositiveButton(t("⛰ Download topo now", "⛰ دانلود توپوگرافی همین حالا", "⛰ Scarica topografia ora"),
                        (d, w) -> confirmTopoDownload(t("Rome + Prima Porta", "رم + پریما پورتا", "Roma + Prima Porta"), 41.80, 42.06, 12.35, 12.65))
                    .setNegativeButton(t("Later", "بعداً", "Dopo"), null).show();
            } else {
                enableTopo();
                toast(t("This map is already downloaded ✓ — topo is ON", "این نقشه قبلاً دانلود شده است ✓ — توپوگرافی روشن است", "Questa mappa è già scaricata ✓ — topografia attiva"));
            }
            return;
        }
        double estMb = missing * 90.0 / 1024.0;
        new AlertDialog.Builder(this)
            .setTitle(name)
            .setMessage(t("Download " + missing + " map squares (about " + String.format(Locale.US, "%.0f", estMb) + " MB)? Use Wi-Fi if you can. Afterwards the map works with no internet.",
                          missing + " مربع نقشه دانلود شود (حدود " + String.format(Locale.US, "%.0f", estMb) + " مگابایت)؟ اگر می‌توانید با وای‌فای دانلود کنید. بعد از آن نقشه بدون اینترنت کار می‌کند.",
                          "Scaricare " + missing + " quadrati di mappa (circa " + String.format(Locale.US, "%.0f", estMb) + " MB)? Usa il Wi-Fi se puoi. Poi la mappa funziona senza internet."))
            .setPositiveButton(t("Download", "دانلود", "Scarica"), (d, w) ->
                startDownload(name, minLat, maxLat, minLon, maxLon, zMin, zMax, missing))
            .setNegativeButton(t("Cancel", "لغو", "Annulla"), null).show();
    }
    private String fetchTileTemplate() {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://tiles.openfreemap.org/planet").openConnection();
            conn.setConnectTimeout(15000); conn.setReadTimeout(20000);
            conn.setRequestProperty("User-Agent", UA);
            if (conn.getResponseCode() != 200) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            InputStream in = conn.getInputStream(); byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            JSONObject tj = new JSONObject(bos.toString("UTF-8"));
            String tpl = tj.getJSONArray("tiles").getString(0);
            if (!tpl.startsWith("https://tiles.openfreemap.org/")) return null;
            return tpl;
        } catch (Exception e) { return null; }
        finally { if (conn != null) conn.disconnect(); }
    }
    private static final String UA = "ForestGPS/2.3 (offline forestry GPS; https://github.com/pooyansobhani1981/ForestGPS)";
    private void startDownload(String name, double minLat, double maxLat, double minLon, double maxLon,
                               int zMin, int zMax, int missing) {
        mapDownloading = true; mapCancel = false;
        if (btnMapCancel != null) btnMapCancel.setVisibility(View.VISIBLE);
        new Thread(() -> {
            int done = 0, failed = 0; long bytes = 0;
            String tpl = fetchTileTemplate();
            if (tpl == null) failed = missing;
            else outer:
            for (int z = zMin; z <= zMax; z++) {
                int x1 = tileX(minLon, z), x2 = tileX(maxLon, z);
                int y1 = tileY(maxLat, z), y2 = tileY(minLat, z);
                for (int x = x1; x <= x2; x++) for (int y = y1; y <= y2; y++) {
                    if (mapCancel || bytes > 50L * 1024 * 1024) break outer;
                    File f = tileFile(z, x, y);
                    if (f.exists()) continue;
                    long got = downloadTile(tpl, z, x, y, f);
                    if (got >= 0) { done++; bytes += got; } else failed++;
                    final int dNow = done, fNow = failed;
                    if ((done + failed) % 5 == 0) runOnUiThread(() -> {
                        if (tvMapStatus != null) tvMapStatus.setText(
                            t("Downloading map… ", "در حال دانلود نقشه… ", "Scaricamento mappa… ")
                            + (dNow + fNow) + " / " + missing);
                    });
                    try { Thread.sleep(30); } catch (InterruptedException ignored) {}
                }
            }
            final int dFinal = done, fFinal = failed; final boolean cancelled = mapCancel;
            mapDownloading = false;
            runOnUiThread(() -> {
                synchronized (tileCache) { tileCache.clear(); }
                if (btnMapCancel != null) btnMapCancel.setVisibility(View.GONE);
                refreshMapStatus(); refreshTopoUi();
                if (offlineMap != null) offlineMap.invalidate();
                boolean topoMissingRome = topoMissing(41.80, 42.06, 12.35, 12.65) > 0;
                toast(cancelled
                    ? t("Download stopped. Downloaded part is kept.", "دانلود متوقف شد. بخش دانلودشده نگه داشته شد.", "Scaricamento fermato. La parte scaricata resta.")
                    : t("Street map downloaded ✓ " + dFinal + " squares" + (fFinal > 0 ? ", " + fFinal + " failed (try again)" : "")
                            + (topoMissingRome ? " — for contour lines, tap the orange ⛰ topo button under the map" : ""),
                        "نقشهٔ خیابان‌ها دانلود شد ✓ " + dFinal + " مربع" + (fFinal > 0 ? "، " + fFinal + " ناموفق (دوباره تلاش کنید)" : "")
                            + (topoMissingRome ? " — برای خطوط تراز دکمهٔ نارنجی ⛰ توپوگرافی زیر نقشه را بزنید" : ""),
                        "Mappa stradale scaricata ✓ " + dFinal + " quadrati" + (fFinal > 0 ? ", " + fFinal + " falliti (riprova)" : "")
                            + (topoMissingRome ? " — per le curve di livello tocca il pulsante arancione ⛰ sotto la mappa" : "")));
            });
        }).start();
    }
    // Returns bytes saved, or -1. Only validated vector tiles are saved:
    // blocked/error images or HTML can never enter the cache.
    private long downloadTile(String tpl, int z, int x, int y, File f) {
        HttpURLConnection conn = null;
        try {
            String u = tpl.replace("{z}", "" + z).replace("{x}", "" + x).replace("{y}", "" + y);
            conn = (HttpURLConnection) new URL(u).openConnection();
            conn.setConnectTimeout(15000); conn.setReadTimeout(20000);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept-Encoding", "gzip");
            int code = conn.getResponseCode();
            if (code == 429) { // respect rate limit
                int wait = 5;
                try { wait = Math.min(60, Integer.parseInt(conn.getHeaderField("Retry-After"))); } catch (Exception ignored) {}
                Thread.sleep(wait * 1000L);
                return -1;
            }
            if (code == 204) { // genuinely empty tile
                f.getParentFile().mkdirs();
                new FileOutputStream(f).close();
                return 0;
            }
            if (code != 200) return -1;
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); if (bos.size() > 4 * 1024 * 1024) return -1; }
            in.close();
            byte[] data = bos.toByteArray();
            if (data.length >= 2 && (data[0] & 0xff) == 0x1f && (data[1] & 0xff) == 0x8b) {
                GZIPInputStream gz = new GZIPInputStream(new java.io.ByteArrayInputStream(data));
                ByteArrayOutputStream out2 = new ByteArrayOutputStream();
                while ((n = gz.read(buf)) > 0) out2.write(buf, 0, n);
                gz.close(); data = out2.toByteArray();
            }
            if (data.length == 0) { f.getParentFile().mkdirs(); new FileOutputStream(f).close(); return 0; }
            data = filterMvt(data);
            if (data == null || parseMvt(data) == null) return -1; // not vector data: never cache
            f.getParentFile().mkdirs();
            File tmp = new File(f.getParentFile(), f.getName() + ".part");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(data); out.close();
            if (!tmp.renameTo(f)) { tmp.delete(); return -1; }
            return data.length;
        } catch (Exception e) {
            return -1;
        } finally { if (conn != null) conn.disconnect(); }
    }
    private void deleteMapsDialog() {
        int count = dirCount(tilesDir());
        if (count == 0) { toast(t("No downloaded map", "نقشهٔ دانلودشده‌ای نیست", "Nessuna mappa scaricata")); return; }
        double mb = dirSize(tilesDir()) / 1048576.0;
        new AlertDialog.Builder(this)
            .setMessage(t("Delete downloaded maps (" + count + " squares, " + String.format(Locale.US, "%.1f", mb) + " MB)? Waypoints, tracks and areas stay.",
                          "نقشه‌های دانلودشده حذف شوند (" + count + " مربع، " + String.format(Locale.US, "%.1f", mb) + " مگابایت)؟ نقطه‌ها، مسیرها و محدوده‌ها می‌مانند.",
                          "Eliminare le mappe scaricate (" + count + " quadrati, " + String.format(Locale.US, "%.1f", mb) + " MB)? Punti, tracce e aree restano."))
            .setPositiveButton(t("Delete", "حذف", "Elimina"), (d, w) -> {
                deleteRec(tilesDir());
                synchronized (tileCache) { tileCache.clear(); }
                refreshMapStatus();
                if (offlineMap != null) offlineMap.invalidate();
                toast(t("Maps deleted", "نقشه‌ها حذف شدند", "Mappe eliminate"));
            })
            .setNegativeButton(t("Cancel", "لغو", "Annulla"), null).show();
    }
    private void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) { File[] k = f.listFiles(); if (k != null) for (File c : k) deleteRec(c); }
        f.delete();
    }
    private List<VLayer> tileLayers(int z, int x, int y) {
        String key = z + "/" + x + "/" + y;
        synchronized (tileCache) {
            List<VLayer> v = tileCache.get(key);
            if (v != null) return v;
        }
        File f = tileFile(z, x, y);
        if (!f.exists()) return null;
        List<VLayer> v;
        try {
            if (f.length() == 0) v = new ArrayList<>();
            else {
                byte[] data = new byte[(int) f.length()];
                FileInputStream in = new FileInputStream(f);
                int off = 0, n;
                while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) off += n;
                in.close();
                v = parseMvt(data);
                if (v == null) { f.delete(); return null; } // purge invalid/blocked tile
            }
        } catch (Exception e) { return null; }
        synchronized (tileCache) {
            if (tileCache.size() > 60) tileCache.clear();
            tileCache.put(key, v);
        }
        return v;
    }

    // ----- minimal Mapbox Vector Tile (MVT) parser -----
    static class VFeature {
        int type; // 1 point, 2 line, 3 polygon
        Map<String, Object> tags = new HashMap<>();
        List<List<float[]>> paths = new ArrayList<>(); // subpaths in extent coords
    }
    static class VLayer {
        String name; int extent = 4096;
        List<VFeature> features = new ArrayList<>();
    }
    private static class Pb {
        final byte[] d; int pos, end;
        Pb(byte[] d, int pos, int end) { this.d = d; this.pos = pos; this.end = end; }
        long varint() {
            long r = 0; int shift = 0;
            while (pos < end) {
                int b = d[pos++] & 0xff;
                r |= (long) (b & 0x7f) << shift;
                if ((b & 0x80) == 0) return r;
                shift += 7; if (shift > 63) break;
            }
            return r;
        }
        void skip(int wire) {
            if (wire == 0) varint();
            else if (wire == 1) pos += 8;
            else if (wire == 2) pos += (int) varint();
            else if (wire == 5) pos += 4;
            else pos = end;
            if (pos > end) pos = end;
        }
    }
    private static Object parseValue(byte[] d, int pos, int len) {
        Pb p = new Pb(d, pos, pos + len);
        Object val = null;
        while (p.pos < p.end) {
            long tag = p.varint(); int field = (int) (tag >> 3), wire = (int) (tag & 7);
            if (field == 1 && wire == 2) { int l = (int) p.varint(); val = new String(d, p.pos, Math.min(l, p.end - p.pos), StandardCharsets.UTF_8); p.pos += l; }
            else if (field == 2 && wire == 5) { int bits = (d[p.pos] & 0xff) | ((d[p.pos+1] & 0xff) << 8) | ((d[p.pos+2] & 0xff) << 16) | ((d[p.pos+3] & 0xff) << 24); val = (double) Float.intBitsToFloat(bits); p.pos += 4; }
            else if (field == 3 && wire == 1) { long bits = 0; for (int i = 0; i < 8; i++) bits |= (long) (d[p.pos+i] & 0xff) << (8*i); val = Double.longBitsToDouble(bits); p.pos += 8; }
            else if ((field == 4 || field == 5) && wire == 0) val = p.varint();
            else if (field == 6 && wire == 0) { long v = p.varint(); val = (v >>> 1) ^ -(v & 1); }
            else if (field == 7 && wire == 0) val = p.varint() != 0;
            else p.skip(wire);
        }
        return val;
    }
    // Keep only layers we render (drops poi/housenumber/etc.) so a city
    // download stays well under OpenFreeMap's 50 MB offline limit.
    static byte[] filterMvt(byte[] d) {
        try {
            java.util.Set<String> keep = new HashSet<>(java.util.Arrays.asList(
                "landcover", "park", "landuse", "water", "waterway", "building",
                "transportation", "transportation_name", "place", "boundary", "aeroway"));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Pb top = new Pb(d, 0, d.length);
            while (top.pos < top.end) {
                int start = top.pos;
                long tag = top.varint(); int field = (int) (tag >> 3), wire = (int) (tag & 7);
                if (field != 3 || wire != 2) { top.skip(wire); continue; }
                int len = (int) top.varint();
                if (len < 0 || top.pos + len > top.end) return null;
                String name = null;
                Pb lp = new Pb(d, top.pos, top.pos + len);
                while (lp.pos < lp.end && name == null) {
                    long lt = lp.varint(); int lf = (int) (lt >> 3), lw = (int) (lt & 7);
                    if (lf == 1 && lw == 2) {
                        int ll = (int) lp.varint();
                        name = new String(d, lp.pos, Math.min(ll, lp.end - lp.pos), StandardCharsets.UTF_8);
                    } else lp.skip(lw);
                }
                if (name != null && keep.contains(name)) out.write(d, start, (top.pos + len) - start);
                top.pos += len;
            }
            return out.size() == 0 ? null : out.toByteArray();
        } catch (Exception e) { return null; }
    }
    // Returns null if bytes are not a valid MVT tile (e.g. blocked image/HTML).
    static List<VLayer> parseMvt(byte[] d) {
        try {
            if (d == null || d.length == 0) return null;
            // reject PNG/JPEG/HTML outright
            if ((d[0] & 0xff) == 0x89 || (d[0] & 0xff) == 0xff || d[0] == '<') return null;
            List<VLayer> layers = new ArrayList<>();
            Pb top = new Pb(d, 0, d.length);
            while (top.pos < top.end) {
                long tag = top.varint(); int field = (int) (tag >> 3), wire = (int) (tag & 7);
                if (field != 3 || wire != 2) { top.skip(wire); continue; }
                int len = (int) top.varint();
                if (len < 0 || top.pos + len > top.end) return null;
                VLayer layer = parseLayer(d, top.pos, len);
                if (layer != null && layer.name != null) layers.add(layer);
                top.pos += len;
            }
            return layers.isEmpty() ? null : layers;
        } catch (Exception e) { return null; }
    }
    private static VLayer parseLayer(byte[] d, int pos, int len) {
        VLayer layer = new VLayer();
        List<String> keys = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        List<int[]> featSpans = new ArrayList<>();
        Pb p = new Pb(d, pos, pos + len);
        while (p.pos < p.end) {
            long tag = p.varint(); int field = (int) (tag >> 3), wire = (int) (tag & 7);
            if (wire != 2 && field != 5) { p.skip(wire); continue; }
            if (field == 5) { layer.extent = (int) p.varint(); continue; }
            int l = (int) p.varint();
            if (l < 0 || p.pos + l > p.end) return null;
            if (field == 1) layer.name = new String(d, p.pos, l, StandardCharsets.UTF_8);
            else if (field == 3) keys.add(new String(d, p.pos, l, StandardCharsets.UTF_8));
            else if (field == 4) values.add(parseValue(d, p.pos, l));
            else if (field == 2) featSpans.add(new int[]{p.pos, l});
            p.pos += l;
        }
        for (int[] span : featSpans) {
            VFeature f = parseFeature(d, span[0], span[1], keys, values);
            if (f != null) layer.features.add(f);
        }
        return layer;
    }
    private static VFeature parseFeature(byte[] d, int pos, int len, List<String> keys, List<Object> values) {
        VFeature f = new VFeature();
        List<Integer> tagIdx = new ArrayList<>();
        List<Integer> geom = new ArrayList<>();
        Pb p = new Pb(d, pos, pos + len);
        while (p.pos < p.end) {
            long tag = p.varint(); int field = (int) (tag >> 3), wire = (int) (tag & 7);
            if (field == 1 && wire == 0) f.type = (int) p.varint(); // MVT: type=1, tags=2, id=3, geometry=4
            else if ((field == 2 || field == 4) && wire == 2) {
                int l = (int) p.varint(); int e = Math.min(p.end, p.pos + l);
                List<Integer> dst = field == 2 ? tagIdx : geom;
                Pb q = new Pb(d, p.pos, e);
                while (q.pos < e) dst.add((int) q.varint());
                p.pos = e;
            } else p.skip(wire);
        }
        for (int i = 0; i + 1 < tagIdx.size(); i += 2) {
            int ki = tagIdx.get(i), vi = tagIdx.get(i + 1);
            if (ki >= 0 && ki < keys.size() && vi >= 0 && vi < values.size())
                f.tags.put(keys.get(ki), values.get(vi));
        }
        int cx = 0, cy = 0, i = 0;
        List<float[]> cur = null;
        while (i < geom.size()) {
            int cmdInt = geom.get(i++);
            int cmd = cmdInt & 7, count = cmdInt >> 3;
            if (cmd == 1 || cmd == 2) {
                for (int k = 0; k < count && i + 1 < geom.size(); k++) {
                    int dx = geom.get(i++), dy = geom.get(i++);
                    cx += (dx >>> 1) ^ -(dx & 1);
                    cy += (dy >>> 1) ^ -(dy & 1);
                    if (cmd == 1 && k == 0) { cur = new ArrayList<>(); f.paths.add(cur); }
                    if (cur == null) { cur = new ArrayList<>(); f.paths.add(cur); }
                    cur.add(new float[]{cx, cy});
                }
            } else if (cmd == 7) {
                if (cur != null && !cur.isEmpty()) cur.add(cur.get(0));
            } else break;
        }
        return f.paths.isEmpty() ? null : f;
    }


    // ---------- topographic layer (v2.2): AWS Terrain Tiles DEM ----------
    // Elevation source: Terrain Tiles (Mapzen, a Linux Foundation project)
    // on the Registry of Open Data on AWS — a public dataset, no key, built
    // from open sources (SRTM, GMTED2010, ETOPO1, EU-DEM for Europe and
    // national models); each source's open licence applies and credit is
    // shown on the map. Terrarium PNG tiles at zoom 13 (~19 m per pixel in
    // Rome) are downloaded only when the user asks, sequentially, validated
    // before saving, then contours + hillshade are generated on-device.
    // OpenTopoMap tiles were NOT used: their terms forbid mass/offline
    // downloads. DEM is a model, not a survey: vertical error can be
    // several metres, more under forest canopy.
    private static final int DEM_Z = 13;
    private File demDir() { return new File(getFilesDir(), "dem"); }
    private File demFile(int x, int y) {
        return new File(new File(new File(demDir(), String.valueOf(DEM_Z)), String.valueOf(x)), y + ".png");
    }
    private File topoCacheFile(int x, int y) {
        return new File(new File(getFilesDir(), "topocache"), x + "_" + y + "_v3.png");
    }
    private int topoMissing(double minLat, double maxLat, double minLon, double maxLon) {
        int x1 = tileX(minLon, DEM_Z), x2 = tileX(maxLon, DEM_Z);
        int y1 = tileY(maxLat, DEM_Z), y2 = tileY(minLat, DEM_Z);
        int missing = 0;
        for (int x = x1; x <= x2; x++) for (int y = y1; y <= y2; y++) if (!demFile(x, y).exists()) missing++;
        return missing;
    }
    private void enableTopo() {
        topoOn = true;
        getSharedPreferences("forestgps", MODE_PRIVATE).edit().putBoolean("topoOn", true).apply();
        refreshTopoUi(); if (offlineMap != null) offlineMap.invalidate();
    }
    private void refreshTopoUi() {
        if (btnTopoToggle != null) {
            boolean hasTopo = dirCount(demDir()) > 0;
            btnTopoToggle.setText(!hasTopo
                ? t("⛰ Topo: not downloaded yet — use orange button below", "⛰ توپوگرافی: هنوز دانلود نشده — دکمهٔ نارنجی پایین را بزنید", "⛰ Topografia: non scaricata — usa il pulsante arancione sotto")
                : topoOn
                ? t("⛰ Topo: ON — tap to hide", "⛰ توپوگرافی: روشن — برای پنهان‌کردن بزنید", "⛰ Topografia: ON — tocca per nascondere")
                : t("⛰ Topo: OFF — tap to show", "⛰ توپوگرافی: خاموش — برای نمایش بزنید", "⛰ Topografia: OFF — tocca per mostrare"));
        }
        if (tvTopoStatus == null) return;
        int count = dirCount(demDir());
        double mb = dirSize(demDir()) / 1048576.0;
        if (count == 0) tvTopoStatus.setText(t("⚠ Topo (contour lines) is NOT downloaded yet — it is separate from the street map. Tap the orange ⛰ button above.",
            "⚠ توپوگرافی (خطوط تراز) هنوز دانلود نشده است — از نقشهٔ خیابان‌ها جداست. دکمهٔ نارنجی ⛰ بالا را بزنید.",
            "⚠ La topografia (curve di livello) NON è ancora scaricata — è separata dalla mappa stradale. Tocca il pulsante arancione ⛰ sopra."));
        else tvTopoStatus.setText(t("Topo data: ", "دادهٔ توپوگرافی: ", "Dati topografici: ")
            + count + t(" squares, ", " مربع، ", " quadrati, ") + String.format(Locale.US, "%.1f", mb)
            + t(" MB · contours every 10 m, bold 50 m", " مگابایت · خط تراز هر ۱۰ متر، پررنگ ۵۰ متر", " MB · curve ogni 10 m, grassetto 50 m"));
    }
    private void topoAroundMe() {
        if (lastLoc == null) { toast(t("Wait for GPS position first", "اول منتظر موقعیت GPS بمانید", "Aspetta prima la posizione GPS")); return; }
        double lat = lastLoc.getLatitude(), lon = lastLoc.getLongitude();
        double dLat = 6.0 / 111.0, dLon = 6.0 / (111.0 * Math.cos(Math.toRadians(lat)));
        confirmTopoDownload(t("Around me (6 km)", "اطراف من (۶ کیلومتر)", "Intorno a me (6 km)"),
            lat - dLat, lat + dLat, lon - dLon, lon + dLon);
    }
    private void confirmTopoDownload(String name, double minLat, double maxLat, double minLon, double maxLon) {
        if (mapDownloading) { toast(t("Download already running", "دانلود در حال انجام است", "Scaricamento in corso")); return; }
        int x1 = tileX(minLon, DEM_Z), x2 = tileX(maxLon, DEM_Z);
        int y1 = tileY(maxLat, DEM_Z), y2 = tileY(minLat, DEM_Z);
        int missing = topoMissing(minLat, maxLat, minLon, maxLon);
        if (missing == 0) { enableTopo(); toast(t("This topo is already downloaded ✓ and now ON — contour lines are on the map", "این توپوگرافی قبلاً دانلود شده است ✓ و حالا روشن است — خطوط تراز روی نقشه‌اند", "Questa topografia è già scaricata ✓ ed è attiva — le curve sono sulla mappa")); return; }
        final int miss = missing;
        new AlertDialog.Builder(this)
            .setTitle("⛰ " + name)
            .setMessage(t("Download " + miss + " elevation squares (about " + String.format(Locale.US, "%.0f", miss * 0.12)
                    + " MB)? Use Wi-Fi if you can. Afterwards contours work with no internet.",
                miss + " مربع ارتفاعی دانلود شود (حدود " + String.format(Locale.US, "%.0f", miss * 0.12)
                    + " مگابایت)؟ اگر می‌توانید وای‌فای استفاده کنید. بعد خطوط تراز بدون اینترنت کار می‌کنند.",
                "Scaricare " + miss + " quadrati di elevazione (circa " + String.format(Locale.US, "%.0f", miss * 0.12)
                    + " MB)? Usa il Wi-Fi se puoi. Poi le curve funzionano senza internet."))
            .setPositiveButton(t("Download", "دانلود", "Scarica"), (d, w) -> startTopoDownload(x1, x2, y1, y2, miss))
            .setNegativeButton(t("Cancel", "لغو", "Annulla"), null)
            .show();
    }
    private void startTopoDownload(int x1, int x2, int y1, int y2, int total) {
        mapDownloading = true; mapCancel = false;
        if (btnMapCancel != null) btnMapCancel.setVisibility(View.VISIBLE);
        new Thread(() -> {
            int done = 0, failed = 0;
            outer:
            for (int x = x1; x <= x2; x++) for (int y = y1; y <= y2; y++) {
                if (mapCancel) break outer;
                File f = demFile(x, y);
                if (f.exists()) continue;
                if (downloadDemTile(x, y, f)) done++; else failed++;
                final int dNow = done + failed;
                handler.post(() -> { if (tvTopoStatus != null) tvTopoStatus.setText(
                    t("Downloading topo… ", "در حال دانلود توپوگرافی… ", "Scaricamento topografia… ") + dNow + " / " + total); });
            }
            final int dFinal = done, fFinal = failed; final boolean cancelled = mapCancel;
            mapDownloading = false;
            handler.post(() -> {
                if (btnMapCancel != null) btnMapCancel.setVisibility(View.GONE);
                synchronized (topoCache) { topoCache.clear(); }
                demElevKey = null; demElev = null;
                if (dFinal > 0) enableTopo(); else refreshTopoUi();
                if (offlineMap != null) offlineMap.invalidate();
                toast(cancelled
                    ? t("Download stopped. Downloaded part is kept.", "دانلود متوقف شد. بخش دانلودشده نگه داشته شد.", "Scaricamento fermato. La parte scaricata resta.")
                    : t("Topo downloaded ✓ " + dFinal + " squares" + (fFinal > 0 ? ", " + fFinal + " failed (try again)" : ""),
                        "توپوگرافی دانلود شد ✓ " + dFinal + " مربع" + (fFinal > 0 ? "، " + fFinal + " ناموفق (دوباره تلاش کنید)" : ""),
                        "Topografia scaricata ✓ " + dFinal + " quadrati" + (fFinal > 0 ? ", " + fFinal + " falliti (riprova)" : "")));
            });
        }).start();
    }
    // Only a real terrarium PNG (256x256, plausible elevations) is saved.
    private boolean downloadDemTile(int x, int y, File f) {
        HttpURLConnection conn = null;
        try {
            String url = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/" + DEM_Z + "/" + x + "/" + y + ".png";
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestProperty("User-Agent", UA);
            conn.setConnectTimeout(15000); conn.setReadTimeout(30000);
            if (conn.getResponseCode() != 200) return false;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[16384]; int n;
                while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); if (bos.size() > 4000000) return false; }
            }
            byte[] data = bos.toByteArray();
            if (data.length < 100 || (data[0] & 0xFF) != 0x89 || data[1] != 'P' || data[2] != 'N' || data[3] != 'G') return false;
            Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (bm == null || bm.getWidth() != 256 || bm.getHeight() != 256) return false;
            int ok = 0;
            for (int j = 0; j < 256; j += 16) for (int i = 0; i < 256; i += 16) {
                int px = bm.getPixel(i, j);
                double e = Color.red(px) * 256.0 + Color.green(px) + Color.blue(px) / 256.0 - 32768;
                if (e > -500 && e < 9000) ok++;
            }
            if (ok < 200) return false;
            f.getParentFile().mkdirs();
            File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(data); }
            return tmp.renameTo(f);
        } catch (Exception e) {
            return false;
        } finally { if (conn != null) conn.disconnect(); }
    }
    private void deleteTopoDialog() {
        int count = dirCount(demDir());
        if (count == 0) { toast(t("No topo data", "دادهٔ توپوگرافی نیست", "Nessun dato topografico")); return; }
        double mb = dirSize(demDir()) / 1048576.0;
        new AlertDialog.Builder(this)
            .setTitle(t("Delete topo data?", "دادهٔ توپوگرافی حذف شود؟", "Eliminare i dati topografici?"))
            .setMessage(t("Delete topo data (" + count + " squares, " + String.format(Locale.US, "%.1f", mb) + " MB)? Map, waypoints, tracks and areas stay.",
                "دادهٔ توپوگرافی حذف شود (" + count + " مربع، " + String.format(Locale.US, "%.1f", mb) + " مگابایت)؟ نقشه، نقطه‌ها، مسیرها و محدوده‌ها می‌مانند.",
                "Eliminare i dati topografici (" + count + " quadrati, " + String.format(Locale.US, "%.1f", mb) + " MB)? Mappa, punti, tracce e aree restano."))
            .setPositiveButton(t("Delete", "حذف", "Elimina"), (d, w) -> {
                deleteRec(demDir()); deleteRec(new File(getFilesDir(), "topocache"));
                synchronized (topoCache) { topoCache.clear(); }
                demElevKey = null; demElev = null;
                refreshTopoUi(); if (offlineMap != null) offlineMap.invalidate();
            })
            .setNegativeButton(t("Cancel", "لغو", "Annulla"), null)
            .show();
    }
    // Elevation (m) at a position from downloaded DEM, NaN if not downloaded.
    private double demElevation(double lat, double lon) {
        int x = tileX(lon, DEM_Z), y = tileY(lat, DEM_Z);
        String key = x + "/" + y;
        if (!key.equals(demElevKey)) {
            demElev = decodeDem(x, y); demElevKey = key;
        }
        if (demElev == null) return Double.NaN;
        double ws = 256.0 * Math.pow(2, DEM_Z);
        double px = (lon + 180.0) / 360.0 * ws - x * 256.0;
        double r = Math.toRadians(Math.max(-85.05, Math.min(85.05, lat)));
        double py = (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * ws - y * 256.0;
        int i = Math.max(0, Math.min(255, (int) px)), j = Math.max(0, Math.min(255, (int) py));
        return demElev[j * 256 + i];
    }
    private float[] decodeDem(int x, int y) {
        File f = demFile(x, y);
        if (!f.exists()) return null;
        Bitmap bm = BitmapFactory.decodeFile(f.getAbsolutePath());
        if (bm == null || bm.getWidth() != 256 || bm.getHeight() != 256) { f.delete(); return null; }
        int[] px = new int[256 * 256];
        bm.getPixels(px, 0, 256, 0, 0, 256, 256);
        float[] e = new float[256 * 256];
        for (int k = 0; k < px.length; k++)
            e[k] = (float) (Color.red(px[k]) * 256.0 + Color.green(px[k]) + Color.blue(px[k]) / 256.0 - 32768);
        return e;
    }
    // Hillshade + contour bitmap for one DEM tile, cached in memory and on disk.
    private Bitmap topoBitmap(int x, int y) {
        String key = x + "/" + y;
        synchronized (topoCache) {
            Bitmap b = topoCache.get(key);
            if (b != null) return b;
        }
        File cache = topoCacheFile(x, y);
        Bitmap bm = null;
        if (cache.exists()) bm = BitmapFactory.decodeFile(cache.getAbsolutePath());
        if (bm == null) {
            float[] e = decodeDem(x, y);
            if (e == null) return null;
            bm = renderTopo(e, y);
            try {
                cache.getParentFile().mkdirs();
                try (FileOutputStream out = new FileOutputStream(cache)) { bm.compress(Bitmap.CompressFormat.PNG, 100, out); }
            } catch (Exception ignored) {}
        }
        synchronized (topoCache) {
            if (topoCache.size() > 24) topoCache.clear();
            topoCache.put(key, bm);
        }
        return bm;
    }
    private Bitmap renderTopo(float[] e, int tileY) {
        // ground size of one DEM pixel at this tile's latitude
        double n = Math.pow(2, DEM_Z);
        double latRad = Math.atan(Math.sinh(Math.PI * (1 - 2 * (tileY + 0.5) / n)));
        double cell = 156543.03392 * Math.cos(latRad) / n; // metres per pixel
        int[] px = new int[256 * 256];
        for (int j = 0; j < 256; j++) for (int i = 0; i < 256; i++) {
            int iL = Math.max(0, i - 1), iR = Math.min(255, i + 1);
            int jU = Math.max(0, j - 1), jD = Math.min(255, j + 1);
            double dzdx = (e[j * 256 + iR] - e[j * 256 + iL]) / ((iR - iL) * cell);
            double dzdy = (e[jD * 256 + i] - e[jU * 256 + i]) / ((jD - jU) * cell); // south positive
            // light from north-west, 45 degrees up
            double shade = (dzdx * 0.5 + dzdy * 0.5 + 0.7071) / Math.sqrt(dzdx * dzdx + dzdy * dzdy + 1);
            // shade ~0.707 on flat ground: darken slopes facing away, lighten facing light
            if (shade < 0.7071) {
                int a = (int) Math.min(180, (0.7071 - shade) * 440);
                px[j * 256 + i] = Color.argb(a, 70, 58, 44);
            } else if (shade > 0.78) {
                int a = (int) Math.min(95, (shade - 0.78) * 300);
                px[j * 256 + i] = Color.argb(a, 255, 252, 240);
            }
        }
        Bitmap bm = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        bm.setPixels(px, 0, 256, 0, 0, 256, 256);
        Canvas c = new Canvas(bm);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeCap(Paint.Cap.ROUND);
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (float v : e) { if (v < min) min = v; if (v > max) max = v; }
        int start = (int) Math.floor(min / 10.0) * 10;
        for (int level = start; level <= max; level += 10) {
            boolean major = level % 50 == 0;
            paint.setColor(major ? Color.argb(255, 133, 72, 28) : Color.argb(195, 163, 106, 56));
            paint.setStrokeWidth(major ? 2.3f : 1.35f);
            int segCount = 0;
            for (int j = 0; j < 255; j++) for (int i = 0; i < 255; i++) {
                float[] cv = {e[j * 256 + i], e[j * 256 + i + 1], e[(j + 1) * 256 + i + 1], e[(j + 1) * 256 + i]};
                int idx = 0;
                for (int k = 0; k < 4; k++) if (cv[k] > level) idx |= 1 << k;
                if (idx == 0 || idx == 15) continue;
                float[][] pts = {
                    {i + interp(cv[0], cv[1], level), j},
                    {i + 1, j + interp(cv[1], cv[2], level)},
                    {i + interp(cv[3], cv[2], level), j + 1},
                    {i, j + interp(cv[0], cv[3], level)}};
                int[][] pairs;
                switch (idx) {
                    case 1: case 14: pairs = new int[][]{{3, 0}}; break;
                    case 2: case 13: pairs = new int[][]{{0, 1}}; break;
                    case 3: case 12: pairs = new int[][]{{3, 1}}; break;
                    case 4: case 11: pairs = new int[][]{{1, 2}}; break;
                    case 5: pairs = new int[][]{{3, 0}, {1, 2}}; break;
                    case 6: case 9: pairs = new int[][]{{0, 2}}; break;
                    case 7: case 8: pairs = new int[][]{{3, 2}}; break;
                    case 10: pairs = new int[][]{{0, 1}, {2, 3}}; break;
                    default: pairs = new int[0][];
                }
                for (int[] pr : pairs) {
                    c.drawLine(pts[pr[0]][0], pts[pr[0]][1], pts[pr[1]][0], pts[pr[1]][1], paint);
                    // label major contours occasionally along the line
                    if (major && (++segCount % 140) == 70) {
                        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
                        tp.setTextSize(13); tp.setFakeBoldText(true); tp.setTextAlign(Paint.Align.CENTER);
                        String txt = String.valueOf(level);
                        tp.setColor(Color.argb(200, 248, 244, 240));
                        tp.setStyle(Paint.Style.STROKE); tp.setStrokeWidth(3);
                        c.drawText(txt, pts[pr[0]][0], pts[pr[0]][1], tp);
                        tp.setStyle(Paint.Style.FILL); tp.setColor(Color.rgb(120, 66, 26));
                        c.drawText(txt, pts[pr[0]][0], pts[pr[0]][1], tp);
                    }
                }
            }
        }
        return bm;
    }
    private static float interp(float a, float b, float level) {
        if (b == a) return 0.5f;
        float t = (level - a) / (b - a);
        return Math.max(0f, Math.min(1f, t));
    }

    // Slippy-map view over downloaded tiles. Pan with a finger, pinch or
    // +/- to zoom. Live position + heading, waypoints, tracks and areas
    // are drawn on top. Works with no internet once tiles are downloaded.
    private class OfflineMapView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float lastX, lastY; private boolean dragging = false;
        private final ScaleGestureDetector scaler;
        OfflineMapView(Context c) {
            super(c);
            setBackgroundColor(Color.rgb(223, 232, 216));
            scaler = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    double dz = Math.log(d.getScaleFactor()) / Math.log(2);
                    mapZoom = Math.max(12, Math.min(17, mapZoom + dz));
                    invalidate(); return true;
                }
            });
        }
        private double worldSize() { return 256.0 * Math.pow(2, mapZoom); }
        private double[] project(double lat, double lon) {
            double ws = worldSize();
            double x = (lon + 180.0) / 360.0 * ws;
            double r = Math.toRadians(Math.max(-85.05, Math.min(85.05, lat)));
            double y = (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * ws;
            double[] c = projectCenter(ws);
            return new double[]{x - c[0] + getWidth() / 2.0, y - c[1] + getHeight() / 2.0};
        }
        private double[] projectCenter(double ws) {
            double x = (mapCenterLon + 180.0) / 360.0 * ws;
            double r = Math.toRadians(Math.max(-85.05, Math.min(85.05, mapCenterLat)));
            double y = (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * ws;
            return new double[]{x, y};
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            scaler.onTouchEvent(e);
            if (e.getPointerCount() > 1) { dragging = false; return true; }
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = e.getX(); lastY = e.getY(); dragging = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging) return true;
                    float dx = e.getX() - lastX, dy = e.getY() - lastY;
                    lastX = e.getX(); lastY = e.getY();
                    if (Math.abs(dx) + Math.abs(dy) > 2) mapFollow = false;
                    double ws = worldSize();
                    double[] c = projectCenter(ws);
                    double nx = c[0] - dx, ny = c[1] - dy;
                    mapCenterLon = nx / ws * 360.0 - 180.0;
                    double merc = Math.PI * (1 - 2 * ny / ws);
                    mapCenterLat = Math.toDegrees(Math.atan(Math.sinh(merc)));
                    invalidate(); return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    return true;
            }
            return true;
        }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            int W = getWidth(), H = getHeight();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(223, 232, 216)); c.drawRect(0, 0, W, H, paint);
            int z = Math.min(14, (int) Math.floor(mapZoom)); // data zoom; overzoom scales vector crisply
            double scale = Math.pow(2, mapZoom - z);
            double tilePx = 256 * scale;
            double wsZ = 256.0 * Math.pow(2, z);
            double cxZ = (mapCenterLon + 180.0) / 360.0 * wsZ;
            double rC = Math.toRadians(Math.max(-85.05, Math.min(85.05, mapCenterLat)));
            double cyZ = (1 - Math.log(Math.tan(rC) + 1 / Math.cos(rC)) / Math.PI) / 2 * wsZ;
            int tx1 = (int) Math.floor((cxZ - W / 2.0 / scale) / 256);
            int tx2 = (int) Math.floor((cxZ + W / 2.0 / scale) / 256);
            int ty1 = (int) Math.floor((cyZ - H / 2.0 / scale) / 256);
            int ty2 = (int) Math.floor((cyZ + H / 2.0 / scale) / 256);
            // collect visible tiles (exact, else downloaded parent overzoomed)
            List<Object[]> vis = new ArrayList<>(); // layers, left, top, px, extent
            int drawn = 0;
            for (int tx = tx1; tx <= tx2; tx++) for (int ty = ty1; ty <= ty2; ty++) {
                float left = (float) (W / 2.0 + (tx * 256.0 - cxZ) * scale);
                float top = (float) (H / 2.0 + (ty * 256.0 - cyZ) * scale);
                List<VLayer> layers = tileLayers(z, tx, ty);
                if (layers != null) { vis.add(new Object[]{layers, left, top, (float) tilePx, 0f, 0f, 1f}); drawn++; continue; }
                boolean done = false;
                for (int dz = 1; dz <= 2 && z - dz >= 12 && !done; dz++) {
                    int pz = z - dz, px = tx >> dz, py = ty >> dz;
                    List<VLayer> pl = tileLayers(pz, px, py);
                    if (pl == null) continue;
                    float frac = 1f / (1 << dz);
                    float ox = (tx - (px << dz)) * frac, oy = (ty - (py << dz)) * frac;
                    vis.add(new Object[]{pl, left, top, (float) tilePx, ox, oy, frac});
                    drawn++; done = true;
                }
                if (!done) {
                    RectF dest = new RectF(left, top, left + (float) tilePx, top + (float) tilePx);
                    paint.setColor(Color.rgb(232, 238, 226)); c.drawRect(dest, paint);
                    paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1);
                    paint.setColor(Color.rgb(190, 205, 185)); c.drawRect(dest, paint);
                    paint.setStyle(Paint.Style.FILL);
                }
            }
            paint.setColor(Color.rgb(248, 244, 240)); c.drawRect(0, 0, W, H, paint);
            String[] order = {"landcover", "park", "landuse", "water", "aeroway", "building", "waterway", "boundary"};
            for (String ln : order) for (Object[] v : vis) drawVectorLayer(c, v, ln, false);
            if (topoOn) drawTopo(c, W, H);
            for (Object[] v : vis) drawVectorLayer(c, v, "transportation", true);  // road casing
            for (Object[] v : vis) drawVectorLayer(c, v, "transportation", false); // road fill
            Set<String> labelSeen = new HashSet<>();
            for (Object[] v : vis) drawVectorLabels(c, v, labelSeen);
            // saved areas (orange polygon)
            for (JSONObject a : areas) drawJsonPath(c, a.optJSONArray("pts"), true,
                Color.argb(70, 245, 124, 0), Color.rgb(245, 124, 0), 4);
            if (areaRecording && areaPts.size() > 1) drawLocPath(c, areaPts, true, Color.rgb(245, 124, 0), 4);
            // saved + live tracks (purple)
            for (JSONObject tr : tracks) drawJsonPath(c, tr.optJSONArray("pts"), false, 0, Color.rgb(142, 36, 170), 5);
            if (recording && trackPts.size() > 1) drawLocPath(c, trackPts, false, Color.rgb(142, 36, 170), 5);
            // waypoints
            paint.setTextSize(dp(13)); paint.setFakeBoldText(true);
            for (JSONObject w : waypoints) {
                double[] p = project(w.optDouble("lat"), w.optDouble("lon"));
                if (p[0] < -40 || p[0] > W + 40 || p[1] < -40 || p[1] > H + 40) continue;
                paint.setColor(Color.WHITE); c.drawCircle((float) p[0], (float) p[1], dp(8), paint);
                paint.setColor(Color.rgb(198, 40, 40)); c.drawCircle((float) p[0], (float) p[1], dp(6), paint);
                paint.setColor(Color.rgb(40, 40, 40));
                c.drawText(w.optString("name"), (float) p[0] + dp(10), (float) p[1] + dp(4), paint);
            }
            paint.setFakeBoldText(false);
            // live position + heading wedge + accuracy circle
            if (lastLoc != null) {
                double[] p = project(lastLoc.getLatitude(), lastLoc.getLongitude());
                double mPerPx = 156543.03392 * Math.cos(Math.toRadians(lastLoc.getLatitude())) / Math.pow(2, mapZoom);
                if (lastLoc.hasAccuracy() && mPerPx > 0) {
                    paint.setColor(Color.argb(45, 30, 136, 229));
                    c.drawCircle((float) p[0], (float) p[1], (float) (lastLoc.getAccuracy() / mPerPx), paint);
                }
                if (heading >= 0) {
                    c.save(); c.translate((float) p[0], (float) p[1]); c.rotate(heading);
                    Path wedge = new Path();
                    wedge.moveTo(0, -dp(34)); wedge.lineTo(-dp(13), -dp(8)); wedge.lineTo(dp(13), -dp(8)); wedge.close();
                    paint.setColor(Color.argb(190, 30, 136, 229)); c.drawPath(wedge, paint);
                    c.restore();
                }
                paint.setColor(Color.WHITE); c.drawCircle((float) p[0], (float) p[1], dp(10), paint);
                paint.setColor(Color.rgb(30, 136, 229)); c.drawCircle((float) p[0], (float) p[1], dp(7.5f), paint);
            }
            if (drawn == 0) {
                paint.setColor(Color.argb(200, 7, 52, 36));
                RectF box = new RectF(dp(16), H / 2f - dp(44), W - dp(16), H / 2f + dp(44));
                c.drawRoundRect(box, dp(14), dp(14), paint);
                paint.setColor(Color.WHITE); paint.setTextSize(dp(16)); paint.setTextAlign(Paint.Align.CENTER);
                c.drawText(t("No map here yet", "اینجا هنوز نقشه نیست", "Qui non c'è ancora la mappa"), W / 2f, H / 2f - dp(6), paint);
                paint.setTextSize(dp(13));
                c.drawText(t("Download Rome or around-me map below", "نقشهٔ رم یا اطراف من را پایین دانلود کنید", "Scarica sotto la mappa di Roma o intorno a me"), W / 2f, H / 2f + dp(20), paint);
                paint.setTextAlign(Paint.Align.LEFT);
            }
            // elevation at your position from downloaded DEM
            if (topoOn && lastLoc != null) {
                double dem = demElevation(lastLoc.getLatitude(), lastLoc.getLongitude());
                if (!Double.isNaN(dem)) {
                    String txt = "⛰ " + Math.round(dem) + " m · " + t("contours 10 m", "خط تراز ۱۰ متر", "curve 10 m");
                    paint.setTextSize(dp(13)); paint.setFakeBoldText(true);
                    float tw = paint.measureText(txt);
                    paint.setColor(Color.argb(200, 7, 52, 36));
                    c.drawRoundRect(new RectF(dp(8), dp(8), dp(8) + tw + dp(16), dp(38)), dp(10), dp(10), paint);
                    paint.setColor(Color.WHITE); paint.setTextAlign(Paint.Align.LEFT);
                    c.drawText(txt, dp(16), dp(28), paint);
                    paint.setFakeBoldText(false);
                }
            }
            // clear banner if contour lines cannot show here yet
            if (topoOn && !demFile(tileX(mapCenterLon, DEM_Z), tileY(mapCenterLat, DEM_Z)).exists()) {
                String txt = t("⛰ Topo not downloaded here — orange button below map",
                               "⛰ توپوگرافی اینجا دانلود نشده — دکمهٔ نارنجی زیر نقشه",
                               "⛰ Topografia non scaricata qui — pulsante arancione sotto la mappa");
                paint.setTextSize(dp(13)); paint.setFakeBoldText(true);
                float tw = Math.min(W - dp(16), paint.measureText(txt) + dp(16));
                paint.setColor(Color.argb(215, 180, 55, 25));
                c.drawRoundRect(new RectF(dp(8), dp(44), dp(8) + tw, dp(74)), dp(10), dp(10), paint);
                paint.setColor(Color.WHITE); paint.setTextAlign(Paint.Align.LEFT);
                c.drawText(txt, dp(16), dp(64), paint);
                paint.setFakeBoldText(false);
            }
            // north arrow + attribution
            paint.setColor(Color.argb(190, 7, 52, 36));
            c.drawCircle(W - dp(30), dp(34), dp(22), paint);
            Path na = new Path();
            na.moveTo(W - dp(30), dp(20)); na.lineTo(W - dp(37), dp(42)); na.lineTo(W - dp(30), dp(37)); na.lineTo(W - dp(23), dp(42)); na.close();
            paint.setColor(Color.rgb(255, 82, 82)); c.drawPath(na, paint);
            paint.setColor(Color.WHITE); paint.setTextSize(dp(11)); paint.setFakeBoldText(true); paint.setTextAlign(Paint.Align.CENTER);
            c.drawText("N", W - dp(30), dp(16), paint);
            paint.setFakeBoldText(false); paint.setTextAlign(Paint.Align.RIGHT); paint.setTextSize(dp(10));
            paint.setColor(Color.argb(200, 255, 255, 255));
            c.drawRect(W - dp(300), H - dp(20), W, H, paint);
            paint.setColor(Color.rgb(60, 60, 60));
            c.drawText(topoOn ? "© OpenStreetMap · OpenFreeMap · Terrain: Mapzen/AWS" : "© OpenStreetMap contributors · OpenFreeMap · © OpenMapTiles", W - dp(5), H - dp(6), paint);
            paint.setTextAlign(Paint.Align.LEFT);
        }

        private void drawTopo(Canvas c, int W, int H) {
            double scale = Math.pow(2, mapZoom - DEM_Z);
            double tilePx = 256 * scale;
            double ws = 256.0 * Math.pow(2, DEM_Z);
            double cx = (mapCenterLon + 180.0) / 360.0 * ws;
            double rC = Math.toRadians(Math.max(-85.05, Math.min(85.05, mapCenterLat)));
            double cy = (1 - Math.log(Math.tan(rC) + 1 / Math.cos(rC)) / Math.PI) / 2 * ws;
            int tx1 = (int) Math.floor((cx - W / 2.0 / scale) / 256);
            int tx2 = (int) Math.floor((cx + W / 2.0 / scale) / 256);
            int ty1 = (int) Math.floor((cy - H / 2.0 / scale) / 256);
            int ty2 = (int) Math.floor((cy + H / 2.0 / scale) / 256);
            paint.setStyle(Paint.Style.FILL);
            for (int tx = tx1; tx <= tx2; tx++) for (int ty = ty1; ty <= ty2; ty++) {
                Bitmap bm = topoBitmap(tx, ty);
                if (bm == null) continue;
                float left = (float) (W / 2.0 + (tx * 256.0 - cx) * scale);
                float top = (float) (H / 2.0 + (ty * 256.0 - cy) * scale);
                c.drawBitmap(bm, null, new RectF(left, top, left + (float) tilePx, top + (float) tilePx), paint);
            }
        }
        private Path featurePath(VFeature f, float left, float top, float px, int extent,
                                 float ox, float oy, float frac) {
            float k = px / (extent * frac);
            Path path = new Path();
            path.setFillType(Path.FillType.EVEN_ODD);
            for (List<float[]> sub : f.paths) {
                for (int i = 0; i < sub.size(); i++) {
                    float x = left + (sub.get(i)[0] - ox * extent) * k;
                    float y = top + (sub.get(i)[1] - oy * extent) * k;
                    if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                if (f.type == 3) path.close();
            }
            return path;
        }
        private String tag(VFeature f, String key) {
            Object v = f.tags.get(key);
            return v == null ? "" : String.valueOf(v);
        }
        private void drawVectorLayer(Canvas c, Object[] v, String layerName, boolean casing) {
            @SuppressWarnings("unchecked") List<VLayer> layers = (List<VLayer>) v[0];
            float left = (Float) v[1], top = (Float) v[2], px = (Float) v[3];
            float ox = (Float) v[4], oy = (Float) v[5], frac = (Float) v[6];
            for (VLayer layer : layers) {
                if (!layer.name.equals(layerName)) continue;
                c.save();
                c.clipRect(left, top, left + px, top + px);
                for (VFeature f : layer.features) {
                    String cls = tag(f, "class");
                    Path path = featurePath(f, left, top, px, layer.extent, ox, oy, frac);
                    if (layerName.equals("transportation")) {
                        if (f.type != 2) continue;
                        if (cls.equals("rail") || cls.equals("transit")) {
                            if (casing) continue;
                            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(1.2f));
                            paint.setColor(Color.rgb(150, 150, 150)); c.drawPath(path, paint);
                            continue;
                        }
                        float w;
                        int col;
                        if (cls.equals("motorway") || cls.equals("trunk")) { w = 5f; col = Color.rgb(242, 177, 92); }
                        else if (cls.equals("primary")) { w = 4.2f; col = Color.rgb(250, 205, 130); }
                        else if (cls.equals("secondary")) { w = 3.6f; col = Color.rgb(253, 230, 170); }
                        else if (cls.equals("tertiary")) { w = 3f; col = Color.WHITE; }
                        else if (cls.equals("path") || cls.equals("track") || cls.equals("service")) { w = 1.3f; col = Color.rgb(220, 210, 195); }
                        else { w = 2.2f; col = Color.WHITE; }
                        float zoomK = (float) Math.pow(2, Math.max(0, mapZoom - 14));
                        paint.setStyle(Paint.Style.STROKE);
                        paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND);
                        paint.setStrokeWidth(dp(w * zoomK) + (casing ? dp(1.6f) : 0));
                        paint.setColor(casing ? Color.rgb(200, 195, 185) : col);
                        c.drawPath(path, paint);
                        continue;
                    }
                    int fill = 0, stroke = 0; float sw = 1f;
                    if (layerName.equals("water")) fill = Color.rgb(158, 189, 255);
                    else if (layerName.equals("waterway")) { stroke = Color.rgb(140, 185, 240); sw = cls.equals("river") ? 2.4f : 1.2f; }
                    else if (layerName.equals("park")) fill = Color.argb(190, 190, 225, 170);
                    else if (layerName.equals("landcover")) {
                        if (cls.equals("wood")) fill = Color.argb(170, 165, 215, 150);
                        else if (cls.equals("grass")) fill = Color.argb(150, 195, 230, 175);
                        else if (cls.equals("sand")) fill = Color.rgb(247, 239, 195);
                        else if (cls.equals("wetland")) fill = Color.argb(160, 190, 225, 210);
                        else if (cls.equals("ice")) fill = Color.rgb(240, 248, 248);
                        else continue;
                    } else if (layerName.equals("landuse")) {
                        if (cls.equals("residential")) fill = Color.argb(120, 235, 228, 220);
                        else if (cls.equals("cemetery") || cls.equals("pitch") || cls.equals("track")) fill = Color.rgb(210, 230, 195);
                        else if (cls.equals("hospital")) fill = Color.rgb(255, 230, 240);
                        else if (cls.equals("school")) fill = Color.rgb(240, 240, 210);
                        else if (cls.equals("industrial") || cls.equals("commercial")) fill = Color.argb(130, 240, 225, 210);
                        else continue;
                    } else if (layerName.equals("building")) { fill = Color.rgb(228, 218, 210); stroke = Color.rgb(205, 195, 185); sw = 0.6f; }
                    else if (layerName.equals("aeroway")) fill = Color.rgb(232, 230, 228);
                    else if (layerName.equals("boundary")) { stroke = Color.argb(140, 170, 140, 180); sw = 1f; }
                    if (fill != 0 && f.type == 3) {
                        paint.setStyle(Paint.Style.FILL); paint.setColor(fill); c.drawPath(path, paint);
                    }
                    if (stroke != 0) {
                        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(sw));
                        paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND);
                        paint.setColor(stroke); c.drawPath(path, paint);
                    }
                }
                c.restore();
            }
            paint.setStyle(Paint.Style.FILL);
        }
        private void drawVectorLabels(Canvas c, Object[] v, Set<String> seen) {
            @SuppressWarnings("unchecked") List<VLayer> layers = (List<VLayer>) v[0];
            float left = (Float) v[1], top = (Float) v[2], px = (Float) v[3];
            float ox = (Float) v[4], oy = (Float) v[5], frac = (Float) v[6];
            for (VLayer layer : layers) {
                boolean place = layer.name.equals("place");
                boolean road = layer.name.equals("transportation_name");
                boolean park = layer.name.equals("park");
                if (!place && !road && !park) continue;
                if (road && mapZoom < 15) continue;
                float k = px / (layer.extent * frac);
                for (VFeature f : layer.features) {
                    String name = tag(f, "name:" + lang);
                    if (name.isEmpty()) name = tag(f, "name");
                    if (name.isEmpty() || f.paths.isEmpty() || f.paths.get(0).isEmpty()) continue;
                    String cls = tag(f, "class");
                    float size;
                    if (place) {
                        if (cls.equals("city")) size = 17;
                        else if (cls.equals("town")) size = 14;
                        else if (cls.equals("village") || cls.equals("suburb")) size = 12;
                        else if (cls.equals("neighbourhood") || cls.equals("hamlet")) { if (mapZoom < 14) continue; size = 10.5f; }
                        else continue;
                    } else if (park) { if (mapZoom < 14) continue; size = 10.5f; }
                    else size = 10f;
                    // label anchor: first point, or midpoint of longest subpath for roads
                    List<float[]> sub = f.paths.get(0);
                    float[] pt = sub.get(sub.size() / 2);
                    float x = left + (pt[0] - ox * layer.extent) * k;
                    float y = top + (pt[1] - oy * layer.extent) * k;
                    if (x < 0 || x > getWidth() || y < 0 || y > getHeight()) continue;
                    String key = name + "@" + Math.round(x / 90) + "," + Math.round(y / 40);
                    if (!seen.add(key)) continue;
                    paint.setTextAlign(Paint.Align.CENTER);
                    paint.setTextSize(dp(size));
                    paint.setFakeBoldText(place);
                    paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2.6f));
                    paint.setColor(Color.argb(220, 255, 255, 255));
                    c.drawText(name, x, y, paint);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(park ? Color.rgb(60, 110, 60) : Color.rgb(70, 70, 70));
                    c.drawText(name, x, y, paint);
                    paint.setFakeBoldText(false);
                    paint.setTextAlign(Paint.Align.LEFT);
                }
            }
        }
        private void drawJsonPath(Canvas c, JSONArray pts, boolean close, int fill, int stroke, float widthDp) {
            if (pts == null || pts.length() < 2) return;
            Path path = new Path();
            for (int i = 0; i < pts.length(); i++) {
                JSONObject q = pts.optJSONObject(i);
                double[] p = project(q.optDouble("lat"), q.optDouble("lon"));
                if (i == 0) path.moveTo((float) p[0], (float) p[1]); else path.lineTo((float) p[0], (float) p[1]);
            }
            if (close) path.close();
            if (fill != 0) { paint.setStyle(Paint.Style.FILL); paint.setColor(fill); c.drawPath(path, paint); }
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(widthDp));
            paint.setStrokeJoin(Paint.Join.ROUND); paint.setColor(stroke); c.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        private void drawLocPath(Canvas c, List<Location> pts, boolean close, int stroke, float widthDp) {
            if (pts.size() < 2) return;
            Path path = new Path();
            for (int i = 0; i < pts.size(); i++) {
                double[] p = project(pts.get(i).getLatitude(), pts.get(i).getLongitude());
                if (i == 0) path.moveTo((float) p[0], (float) p[1]); else path.lineTo((float) p[0], (float) p[1]);
            }
            if (close) path.close();
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(widthDp));
            paint.setStrokeJoin(Paint.Join.ROUND); paint.setColor(stroke); c.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
        }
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
