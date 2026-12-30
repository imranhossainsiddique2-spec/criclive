package com.criclive.app;

import android.content.Context;
import android.graphics.Color;
import android.util.AttributeSet;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;

/** A transparent web page (the scoreboard) that is drawn into the live video. */
public class OverlayView extends FrameLayout {
    public static volatile String url = "";
    private static WeakReference<OverlayView> inst;
    private final WebView web;

    public OverlayView(Context c, AttributeSet a) {
        super(c, a);
        web = new WebView(c);
        web.setBackgroundColor(Color.TRANSPARENT);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) postDelayed(OverlayView.this::load, 3000);
            }
        });
        addView(web, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        inst = new WeakReference<>(this);
        load();
    }

    private void load() {
        String u = url;
        web.loadUrl(u == null || u.isEmpty() ? "about:blank" : u);
    }

    public static void setUrl(String u) {
        url = u;
        OverlayView v = inst == null ? null : inst.get();
        if (v != null) v.post(v::load);
    }
}
