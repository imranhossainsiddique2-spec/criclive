package com.criclive.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;
import com.pedro.common.ConnectChecker;
import com.pedro.encoder.input.gl.render.filters.object.ViewSurfaceFilterRender;
import com.pedro.library.rtmp.RtmpCamera2;
import com.pedro.library.view.OpenGlView;

import java.util.Locale;

public class MainActivity extends Activity implements ConnectChecker, SurfaceHolder.Callback {
    private OpenGlView gl;
    private RtmpCamera2 cam;
    private TextView status;
    private Button btnMain;
    private SharedPreferences sp;
    private ViewSurfaceFilterRender overlay;
    private final Handler h = new Handler(Looper.getMainLooper());

    private boolean surfaceReady = false;
    private boolean filterSet = false;
    private boolean ready = false;
    private String platformKey = "";
    private String platformLabel = "";
    private long liveStart = 0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            long s = (SystemClock.elapsedRealtime() - liveStart) / 1000;
            say(String.format(Locale.US, "\u25cf LIVE  %02d:%02d  \u00b7  %s", s / 60, s % 60, platformLabel));
            h.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_main);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);

        sp = getSharedPreferences("criclive", MODE_PRIVATE);
        OverlayView.url = sp.getString("score_url", "");

        gl = findViewById(R.id.preview);
        status = findViewById(R.id.status);
        btnMain = findViewById(R.id.btnMain);
        cam = new RtmpCamera2(gl, this);
        gl.getHolder().addCallback(this);

        btnMain.setOnClickListener(v -> onMain());
        findViewById(R.id.btnScore).setOnClickListener(v -> scoreDialog());
        findViewById(R.id.btnFlip).setOnClickListener(v -> {
            try {
                cam.switchCamera();
            } catch (Exception e) {
                toast("Cannot switch camera");
            }
        });

        if (!hasPerms() && Build.VERSION.SDK_INT >= 23) {
            requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, 7);
        }
    }

    private boolean hasPerms() {
        return Build.VERSION.SDK_INT < 23
                || (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (hasPerms()) startCamera();
        else say("Camera and microphone permission are needed");
    }

    private void say(String s) {
        status.setText(s);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    // ---- camera + overlay ----

    private void startCamera() {
        if (!surfaceReady || !hasPerms() || cam.isOnPreview()) return;
        if (!cam.prepareVideo(1280, 720, 2500 * 1000)) {
            say("This phone cannot encode 1280x720 video");
            return;
        }
        cam.startPreview();
        filterSet = false;
        h.postDelayed(this::attachOverlay, 900);
        say(ready ? "Ready for " + platformLabel + ". Tap Go Live" : "Camera ready");
    }

    private void attachOverlay() {
        if (filterSet || !cam.isOnPreview()) return;
        try {
            overlay = new ViewSurfaceFilterRender();
            overlay.setScale(100f, 100f);
            overlay.setPosition(0f, 0f);
            overlay.setView(R.layout.overlay_view);
            cam.getGlInterface().clearFilters();
            cam.getGlInterface().setFilter(overlay);
            filterSet = true;
        } catch (Exception e) {
            say("Scoreboard overlay error: " + e.getMessage());
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        startCamera();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int w, int hh) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        if (cam.isStreaming()) stopLive();
        if (cam.isOnPreview()) cam.stopPreview();
        filterSet = false;
    }

    // ---- Ready / Go Live flow ----

    private void onMain() {
        if (cam.isStreaming()) {
            stopLive();
        } else if (!ready) {
            showPlatforms();
        } else {
            goLive();
        }
    }

    private void showPlatforms() {
        String[] o = {"YouTube", "Facebook", "Other (RTMP)"};
        new AlertDialog.Builder(this).setTitle("Go live on").setItems(o, (d, i) -> askKey(i)).show();
    }

    private void askKey(int i) {
        final String key = i == 0 ? "youtube" : i == 1 ? "facebook" : "custom";
        final String label = i == 0 ? "YouTube" : i == 1 ? "Facebook" : "RTMP";
        String defBase = i == 0 ? "rtmp://a.rtmp.youtube.com/live2"
                : i == 1 ? "rtmps://live-api-s.facebook.com:443/rtmp/" : "";

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        final EditText eu = new EditText(this);
        eu.setHint("Stream URL");
        eu.setSingleLine(true);
        eu.setText(sp.getString(key + "_url", defBase));
        final EditText ek = new EditText(this);
        ek.setHint("Stream key (kept private)");
        ek.setSingleLine(true);
        ek.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        ek.setText(sp.getString(key + "_key", ""));
        box.addView(eu);
        box.addView(ek);

        new AlertDialog.Builder(this)
                .setTitle(label + " stream details")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String u = eu.getText().toString().trim();
                    String k = ek.getText().toString().trim();
                    if (u.isEmpty() || k.isEmpty()) {
                        toast("Enter the stream URL and the stream key");
                        return;
                    }
                    sp.edit().putString(key + "_url", u).putString(key + "_key", k).apply();
                    platformKey = key;
                    platformLabel = label;
                    ready = true;
                    btnMain.setText("Go Live");
                    say("Ready for " + label + ". Tap Go Live");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void goLive() {
        String base = sp.getString(platformKey + "_url", "").trim();
        String key = sp.getString(platformKey + "_key", "").trim();
        if (base.isEmpty() || key.isEmpty()) {
            ready = false;
            showPlatforms();
            return;
        }
        if (!cam.isOnPreview()) startCamera();
        if (!cam.isOnPreview()) {
            toast("Camera is not ready");
            return;
        }
        if (!cam.prepareAudio()) {
            toast("Microphone problem");
            return;
        }
        String url = base.endsWith("/") ? base + key : base + "/" + key;
        btnMain.setEnabled(false);
        say("Connecting to " + platformLabel + "\u2026");
        cam.startStream(url);
    }

    private void stopLive() {
        h.removeCallbacks(tick);
        if (cam.isStreaming()) cam.stopStream();
        btnMain.setEnabled(true);
        btnMain.setText(ready ? "Go Live" : "Ready");
        btnMain.setBackgroundResource(R.drawable.pill_white);
        btnMain.setTextColor(0xFF000000);
        say(ready ? "Stopped. Ready for " + platformLabel : "Camera ready");
    }

    // ---- scoreboard link ----

    private void scoreDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        final EditText e = new EditText(this);
        e.setHint("Scorer phone address, e.g. 192.168.43.1");
        e.setSingleLine(true);
        e.setText(sp.getString("score_url", ""));
        box.addView(e);
        new AlertDialog.Builder(this)
                .setTitle("Scoreboard link")
                .setMessage("Connect this phone to the scorer phone's hotspot, then scan the QR code shown in Cric Mart (Live \u2192 Overlay link).")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> setScore(e.getText().toString()))
                .setNeutralButton("Scan QR", (d, w) -> scanQr())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void setScore(String t) {
        t = t.trim();
        if (!t.isEmpty() && !t.startsWith("http")) {
            t = t.contains(":") ? "http://" + t + "/overlay" : "http://" + t + ":8765/overlay";
        }
        sp.edit().putString("score_url", t).apply();
        OverlayView.setUrl(t);
        say(t.isEmpty() ? "Scoreboard link removed" : "Scoreboard link saved");
    }

    private void scanQr() {
        if (cam.isStreaming()) {
            toast("Stop the live first");
            return;
        }
        if (cam.isOnPreview()) cam.stopPreview();
        filterSet = false;
        new IntentIntegrator(this)
                .setOrientationLocked(false)
                .setBeepEnabled(false)
                .setPrompt("Scan the QR code on the scorer phone")
                .initiateScan();
    }

    @Override
    protected void onActivityResult(int rc, int res, Intent d) {
        IntentResult r = IntentIntegrator.parseActivityResult(rc, res, d);
        if (r != null && r.getContents() != null) setScore(r.getContents());
        super.onActivityResult(rc, res, d);
        h.postDelayed(this::startCamera, 600);
    }

    // ---- ConnectChecker (called from background threads) ----

    @Override
    public void onConnectionStarted(String url) {
    }

    @Override
    public void onConnectionSuccess() {
        runOnUiThread(() -> {
            liveStart = SystemClock.elapsedRealtime();
            btnMain.setEnabled(true);
            btnMain.setText("Stop");
            btnMain.setBackgroundResource(R.drawable.pill_red);
            btnMain.setTextColor(0xFFFFFFFF);
            h.removeCallbacks(tick);
            h.post(tick);
        });
    }

    @Override
    public void onConnectionFailed(final String reason) {
        runOnUiThread(() -> {
            stopLive();
            toast("Connection failed: " + reason);
        });
    }

    @Override
    public void onDisconnect() {
        runOnUiThread(() -> {
            if (!cam.isStreaming()) say("Disconnected");
        });
    }

    @Override
    public void onAuthError() {
        runOnUiThread(() -> {
            stopLive();
            toast("Stream key was rejected");
        });
    }

    @Override
    public void onAuthSuccess() {
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        if (cam.isStreaming()) cam.stopStream();
        if (cam.isOnPreview()) cam.stopPreview();
        super.onDestroy();
    }
}
