package com.criclive.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.app.Dialog;
import android.content.res.Configuration;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import org.json.JSONArray;
import android.graphics.Bitmap;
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
import com.pedro.encoder.input.gl.render.filters.object.ImageFilterRender;
import com.pedro.library.rtmp.RtmpCamera2;
import com.pedro.library.view.OpenGlView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

public class MainActivity extends Activity implements ConnectChecker, SurfaceHolder.Callback {
    private OpenGlView gl;
    private RtmpCamera2 cam;
    private TextView status;
    private TextView scoreLabel;
    private Button btnMain;
    private SharedPreferences sp;
    private ImageFilterRender barFilter;
    private final Handler h = new Handler(Looper.getMainLooper());

    private boolean surfaceReady = false;
    private boolean filterSet = false;
    private boolean ready = false;
    private String platformKey = "";
    private String platformLabel = "";
    private long liveStart = 0;

    private volatile boolean polling = false;
    private volatile String stateUrl = "";
    private volatile boolean portrait = false;
    private volatile boolean scoreOk = false;
    private String lastJson = "";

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
        applyScoreUrl(sp.getString("score_url", ""));
        platformKey = sp.getString("platform", "");
        if (!platformKey.isEmpty() && !"facebook".equals(platformKey) && !sp.getString(platformKey + "_key", "").isEmpty()) {
            ready = true;
            platformLabel = labelOf(platformKey);
        }
        portrait = getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;

        gl = findViewById(R.id.preview);
        status = findViewById(R.id.status);
        scoreLabel = findViewById(R.id.score);
        btnMain = findViewById(R.id.btnMain);
        btnMain.setText(ready ? "Go Live" : "Ready");
        scoreLabel.setText(stateUrl.isEmpty() ? "Scoreboard: not set" : "Scoreboard: connecting\u2026");
        cam = new RtmpCamera2(gl, this);
        gl.getHolder().addCallback(this);

        btnMain.setOnClickListener(v -> onMain());
        findViewById(R.id.btnScore).setOnClickListener(v -> scoreDialog());
        findViewById(R.id.btnFlip).setOnClickListener(v -> {
            try {
                cam.switchCamera();
            } catch (Throwable e) {
                toast("Cannot switch camera");
            }
        });

        if (!hasPerms() && Build.VERSION.SDK_INT >= 23) {
            requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, 7);
        }
    }

    private static String labelOf(String key) {
        return "youtube".equals(key) ? "YouTube" : "facebook".equals(key) ? "Facebook" : "RTMP";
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

    // ---- camera (portrait and landscape) ----

    private void safeStop() {
        try {
            if (cam.isOnPreview()) cam.stopPreview();
        } catch (Throwable t) {
            // ignore
        }
    }

    private void startCamera() {
        try {
            if (!surfaceReady || !hasPerms() || cam.isOnPreview()) return;
            portrait = getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
            if (!cam.prepareVideo(1280, 720, 2500 * 1000)) {
                say("This phone cannot encode 1280x720 video");
                return;
            }
            cam.startPreview();
            filterSet = false;
            lastJson = "";
            h.postDelayed(this::attachBar, 900);
            say(ready ? "Ready for " + platformLabel + ". Tap Go Live" : "Camera ready");
        } catch (Throwable t) {
            say("Camera error: " + t.getMessage());
        }
    }

    private void attachBar() {
        try {
            if (filterSet || !cam.isOnPreview()) return;
            barFilter = new ImageFilterRender();
            barFilter.setScale(100f, 100f);
            barFilter.setPosition(0f, 0f);
            barFilter.setImage(ScoreBar.render(null, portrait ? 720 : 1280, portrait ? 1280 : 720));
            cam.getGlInterface().clearFilters();
            cam.getGlInterface().setFilter(barFilter);
            filterSet = true;
            startPoller();
        } catch (Throwable e) {
            say("Scoreboard overlay error: " + e.getMessage());
        }
    }

    @Override
    public void onConfigurationChanged(Configuration cfg) {
        super.onConfigurationChanged(cfg);
        portrait = cfg.orientation == Configuration.ORIENTATION_PORTRAIT;
        if (!cam.isStreaming()) {
            safeStop();
            filterSet = false;
            h.postDelayed(this::startCamera, 600);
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
        try {
            if (cam.isStreaming()) stopLive();
        } catch (Throwable t) {
            // ignore
        }
        safeStop();
        filterSet = false;
    }

    // ---- live scoreboard (polled from the scorer phone over the hotspot) ----

    private void applyScoreUrl(String u) {
        u = u == null ? "" : u.trim();
        stateUrl = u.isEmpty() ? "" : (u.contains("/overlay") ? u.replace("/overlay", "/state") : u);
        lastJson = "";
    }

    private static String http(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(2500);
        c.setReadTimeout(2500);
        BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String l;
        while ((l = r.readLine()) != null) sb.append(l);
        r.close();
        return sb.toString();
    }

    private void startPoller() {
        if (polling) return;
        polling = true;
        new Thread(() -> {
            while (polling) {
                try {
                    String u = stateUrl;
                    if (u.isEmpty()) {
                        setLabel("Scoreboard: not set");
                    } else {
                        String json;
                        try {
                            json = http(u);
                        } catch (Exception e) {
                            json = null;
                        }
                        if (json == null) {
                            if (scoreOk || lastJson.isEmpty() || !"X".equals(lastJson)) {
                                pushBitmap(null);
                                lastJson = "X";
                            }
                            scoreOk = false;
                            setLabel("Scoreboard: cannot reach the scorer phone");
                        } else {
                            scoreOk = true;
                            setLabel("Scoreboard: connected");
                            if (!json.equals(lastJson)) {
                                lastJson = json;
                                pushBitmap(new JSONObject(json));
                            }
                        }
                    }
                } catch (Throwable t) {
                    // keep polling
                }
                try {
                    Thread.sleep(700);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }).start();
    }

    private void pushBitmap(JSONObject s) {
        ImageFilterRender f = barFilter;
        if (f == null) return;
        boolean p = portrait;
        Bitmap b = ScoreBar.render(s, p ? 720 : 1280, p ? 1280 : 720);
        f.setImage(b);
    }

    private void setLabel(final String t) {
        runOnUiThread(() -> scoreLabel.setText(t));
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
        new AlertDialog.Builder(this).setTitle("Go live on").setItems(o, (d, i) -> {
            if (i == 1) startFacebook();
            else askKey(i);
        }).show();
    }

    private void askKey(int i) {
        final String key = i == 0 ? "youtube" : i == 1 ? "facebook" : "custom";
        final String label = labelOf(key);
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
                    sp.edit().putString(key + "_url", u).putString(key + "_key", k)
                            .putString("platform", key).apply();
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
        if ("facebook".equals(platformKey)) {
            goLiveFacebook();
            return;
        }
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
        // keep the phone in the shape (portrait or landscape) it is held in for the whole live
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        String url = base.endsWith("/") ? base + key : base + "/" + key;
        btnMain.setEnabled(false);
        say("Connecting to " + platformLabel + "\u2026");
        cam.startStream(url);
    }

    private void stopLive() {
        h.removeCallbacks(tick);
        if (!fbLiveId.isEmpty()) {
            final String lid = fbLiveId;
            final String tok = fbTargetToken;
            fbLiveId = "";
            new Thread(() -> {
                try {
                    req("POST", "https://graph.facebook.com/" + FB_V + "/" + lid, "end_live_video=true&access_token=" + enc(tok));
                } catch (Exception e) {
                    // ignore
                }
            }).start();
        }
        try {
            if (cam.isStreaming()) cam.stopStream();
        } catch (Throwable t) {
            // ignore
        }
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        btnMain.setEnabled(true);
        btnMain.setText(ready ? "Go Live" : "Ready");
        btnMain.setBackgroundResource(R.drawable.pill_white);
        btnMain.setTextColor(0xFF000000);
        say(ready ? "Stopped. Ready for " + platformLabel : "Camera ready");
    }

    // ---- Facebook login, profile / page picker and live ----

    private static final String FB_V = "v26.0";
    private static final String FB_REDIRECT = "https://www.facebook.com/connect/login_success.html";
    private static final String FB_SCOPE = "public_profile,pages_show_list,pages_read_engagement,pages_manage_posts,publish_video";

    private String fbUserToken = "";
    private String fbUserId = "";
    private String fbUserName = "";
    private String fbTargetId = "";
    private String fbTargetName = "";
    private String fbTargetToken = "";
    private boolean fbTargetIsProfile = false;
    private String fbPrivacy = "EVERYONE";
    private String fbTitle = "Live cricket match";
    private String fbLiveId = "";

    private static String enc(String v) {
        try {
            return java.net.URLEncoder.encode(v, "UTF-8");
        } catch (Exception e) {
            return v;
        }
    }

    private static String req(String method, String u, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        if (body != null) {
            c.setDoOutput(true);
            byte[] bb = body.getBytes("UTF-8");
            c.setFixedLengthStreamingMode(bb.length);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            c.getOutputStream().write(bb);
        }
        int code = c.getResponseCode();
        java.io.InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) throw new Exception("HTTP " + code);
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String l;
        while ((l = r.readLine()) != null) sb.append(l);
        r.close();
        return sb.toString();
    }

    private static void failIfError(JSONObject o) throws Exception {
        if (o.has("error")) throw new Exception(o.getJSONObject("error").optString("message", "Facebook error"));
    }

    private void startFacebook() {
        String appId = sp.getString("fb_app_id", "");
        if (appId.isEmpty()) askAppId();
        else fbLogin(appId);
    }

    private void askAppId() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        final EditText e = new EditText(this);
        e.setHint("Facebook App ID (numbers)");
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(e);
        new AlertDialog.Builder(this)
                .setTitle("Facebook app")
                .setMessage("Paste the App ID from developers.facebook.com. This is a one-time setup.")
                .setView(box)
                .setPositiveButton("Continue", (d, w) -> {
                    String id = e.getText().toString().trim();
                    if (id.isEmpty()) {
                        toast("Enter the App ID");
                        return;
                    }
                    sp.edit().putString("fb_app_id", id).apply();
                    fbLogin(id);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void fbLogin(String appId) {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);
        WebView web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            private boolean done = false;

            private boolean check(String url) {
                if (done || url == null || !url.startsWith(FB_REDIRECT)) return false;
                done = true;
                dlg.dismiss();
                handleFbResult(url);
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return check(r.getUrl().toString());
            }

            @Override
            public void onPageStarted(WebView v, String url, Bitmap f) {
                check(url);
            }
        });
        dlg.setContentView(web);
        dlg.show();
        web.loadUrl("https://www.facebook.com/" + FB_V + "/dialog/oauth?client_id=" + enc(appId)
                + "&redirect_uri=" + enc(FB_REDIRECT) + "&response_type=token&scope=" + enc(FB_SCOPE)
                + "&display=touch");
    }

    private void handleFbResult(String url) {
        String frag = url.contains("#") ? url.substring(url.indexOf('#') + 1) : "";
        Uri f = Uri.parse("http://x/?" + frag);
        String token = f.getQueryParameter("access_token");
        if (token == null || token.isEmpty()) {
            Uri q = Uri.parse(url);
            String why = q.getQueryParameter("error_description");
            if (why == null) why = f.getQueryParameter("error_description");
            toast("Facebook login did not finish" + (why == null ? "" : ": " + why));
            return;
        }
        fbUserToken = token;
        say("Loading your Facebook profile and pages\u2026");
        new Thread(() -> {
            try {
                JSONObject me = new JSONObject(req("GET", "https://graph.facebook.com/" + FB_V
                        + "/me?fields=id,name&access_token=" + enc(fbUserToken), null));
                failIfError(me);
                fbUserId = me.getString("id");
                fbUserName = me.optString("name", "");
                JSONObject pg = new JSONObject(req("GET", "https://graph.facebook.com/" + FB_V
                        + "/me/accounts?fields=id,name,access_token,followers_count&limit=100&access_token="
                        + enc(fbUserToken), null));
                final JSONArray pages = pg.has("data") ? pg.getJSONArray("data") : new JSONArray();
                final String pageErr = pg.has("error") ? pg.getJSONObject("error").optString("message", "") : "";
                runOnUiThread(() -> {
                    if (!pageErr.isEmpty()) toast("Pages could not be loaded: " + pageErr);
                    showTargets(pages);
                });
            } catch (Exception e) {
                runOnUiThread(() -> toast("Facebook: " + e.getMessage()));
            }
        }).start();
    }

    private void showTargets(final JSONArray pages) {
        String[] items = new String[pages.length() + 1];
        items[0] = "\uD83D\uDC64  Your profile \u00b7 " + fbUserName;
        for (int i = 0; i < pages.length(); i++) {
            JSONObject p = pages.optJSONObject(i);
            long fol = p == null ? 0 : p.optLong("followers_count", 0);
            items[i + 1] = "\uD83D\uDCC4  Page \u00b7 " + (p == null ? "" : p.optString("name"))
                    + (fol > 0 ? " \u00b7 " + fol + " followers" : "");
        }
        new AlertDialog.Builder(this)
                .setTitle("Where do you want to go live?")
                .setItems(items, (d, i) -> confirmTarget(i, pages))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmTarget(int i, JSONArray pages) {
        final boolean profile = i == 0;
        String id = fbUserId, name = fbUserName, token = fbUserToken;
        if (!profile) {
            JSONObject p = pages.optJSONObject(i - 1);
            if (p == null) return;
            id = p.optString("id");
            name = p.optString("name");
            token = p.optString("access_token");
        }
        final String fid = id, fname = name, ftoken = token;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        TextView info = new TextView(this);
        info.setTextSize(15);
        info.setText((profile ? "Profile: " : "Page: ") + name + "\nPosting as: " + fbUserName
                + "\nWho can watch: " + (profile ? "choose below" : "Public (Page)"));
        box.addView(info);
        final EditText title = new EditText(this);
        title.setHint("Live title");
        title.setSingleLine(true);
        title.setText(fbTitle);
        box.addView(title);
        final Spinner sp2 = new Spinner(this);
        if (profile) {
            sp2.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                    new String[]{"Public", "Friends", "Only me"}));
            box.addView(sp2);
        }
        new AlertDialog.Builder(this)
                .setTitle("Live on " + (profile ? "your profile" : "this Page"))
                .setView(box)
                .setPositiveButton("Select", (d, w) -> {
                    fbTargetId = fid;
                    fbTargetName = fname;
                    fbTargetToken = ftoken;
                    fbTargetIsProfile = profile;
                    String t = title.getText().toString().trim();
                    fbTitle = t.isEmpty() ? "Live cricket match" : t;
                    int pos = profile ? sp2.getSelectedItemPosition() : 0;
                    fbPrivacy = pos == 1 ? "ALL_FRIENDS" : pos == 2 ? "SELF" : "EVERYONE";
                    platformKey = "facebook";
                    platformLabel = "Facebook \u00b7 " + fname;
                    ready = true;
                    btnMain.setText("Go Live");
                    say("Ready: " + platformLabel + (profile ? " (profile)" : " (Page)") + ". Tap Go Live");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void goLiveFacebook() {
        if (fbTargetId.isEmpty()) {
            ready = false;
            startFacebook();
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
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        btnMain.setEnabled(false);
        say("Creating the Facebook live\u2026");
        new Thread(() -> {
            try {
                String body = "status=LIVE_NOW&title=" + enc(fbTitle) + "&access_token=" + enc(fbTargetToken);
                if (fbTargetIsProfile) body += "&privacy=" + enc("{\"value\":\"" + fbPrivacy + "\"}");
                JSONObject o = new JSONObject(req("POST", "https://graph.facebook.com/" + FB_V + "/"
                        + fbTargetId + "/live_videos", body));
                failIfError(o);
                fbLiveId = o.getString("id");
                final String url = o.optString("secure_stream_url", o.optString("stream_url", ""));
                if (url.isEmpty()) throw new Exception("Facebook did not return a stream address");
                runOnUiThread(() -> {
                    say("Connecting to " + platformLabel + "\u2026");
                    cam.startStream(url);
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    stopLive();
                    toast("Facebook: " + e.getMessage());
                });
            }
        }).start();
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
                .setMessage("Connect this phone to the scorer phone's hotspot, then scan the QR code shown in Cric Mart (Live \u2192 Score link), or type the address.")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> setScore(e.getText().toString()))
                .setNeutralButton("Scan QR", (d, w) -> scanQr())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void setScore(String t) {
        t = t == null ? "" : t.trim();
        if (!t.isEmpty() && !t.startsWith("http")) {
            t = t.contains(":") ? "http://" + t + "/overlay" : "http://" + t + ":8765/overlay";
        }
        sp.edit().putString("score_url", t).apply();
        applyScoreUrl(t);
        say(t.isEmpty() ? "Scoreboard link removed" : "Scoreboard link saved");
        setLabel(t.isEmpty() ? "Scoreboard: not set" : "Scoreboard: connecting\u2026");
    }

    private void scanQr() {
        if (cam.isStreaming()) {
            toast("Stop the live first");
            return;
        }
        safeStop();
        filterSet = false;
        h.postDelayed(() -> {
            try {
                new IntentIntegrator(MainActivity.this)
                        .setOrientationLocked(false)
                        .setBeepEnabled(false)
                        .setPrompt("Scan the QR code on the scorer phone")
                        .initiateScan();
            } catch (Throwable t) {
                toast("Cannot open the QR scanner. Type the address instead.");
                startCamera();
            }
        }, 600);
    }

    @Override
    protected void onActivityResult(int rc, int res, Intent d) {
        try {
            IntentResult r = IntentIntegrator.parseActivityResult(rc, res, d);
            if (r != null && r.getContents() != null) setScore(r.getContents());
        } catch (Throwable t) {
            // ignore
        }
        super.onActivityResult(rc, res, d);
        h.postDelayed(this::startCamera, 700);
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
        polling = false;
        h.removeCallbacksAndMessages(null);
        try {
            if (cam.isStreaming()) cam.stopStream();
        } catch (Throwable t) {
            // ignore
        }
        safeStop();
        super.onDestroy();
    }
}
