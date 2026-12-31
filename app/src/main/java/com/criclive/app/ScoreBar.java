package com.criclive.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import org.json.JSONArray;
import org.json.JSONObject;

/** Draws the TV-style score bar into a transparent bitmap that is laid over the live video. */
public class ScoreBar {
    private static final int NAVY = 0xFF12316E;
    private static final int INK = 0xFF111111;
    private static final int GRAY = 0xFF777777;
    private static final int RED = 0xFFD64545;
    private static final int BLUE = 0xFF2A7DE1;

    public static Bitmap render(JSONObject s, int W, int H) {
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        if (s == null) return bmp;
        int mode = s.optInt("m", 0);
        if (mode == 0) return bmp;
        Canvas c = new Canvas(bmp);
        float u = Math.min(W, H) / 720f;
        if (mode == 2) {
            result(c, s, W, H, u);
        } else if (W >= H) {
            land(c, s, W, H, u);
        } else {
            port(c, s, W, H, u);
        }
        return bmp;
    }

    // ---------- helpers ----------

    private static Paint fill(int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStyle(Paint.Style.FILL);
        return p;
    }

    private static Paint text(int color, float size, boolean bold) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setTextSize(size);
        p.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return p;
    }

    private static String fit(Paint p, String t, float maxW) {
        if (t == null) return "";
        if (maxW <= 0) return "";
        if (p.measureText(t) <= maxW) return t;
        float dots = p.measureText("\u2026");
        int n = p.breakText(t, true, Math.max(0f, maxW - dots), null);
        return t.substring(0, Math.max(0, n)) + "\u2026";
    }

    private static int color(String hex, int def) {
        try {
            return Color.parseColor(hex);
        } catch (Exception e) {
            return def;
        }
    }

    private static void logo(Canvas c, JSONObject t, float cx, float cy, float r) {
        if (t == null) return;
        c.drawCircle(cx, cy, r, fill(color(t.optString("c"), NAVY)));
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(r * 0.12f);
        ring.setColor(0xFFFFFFFF);
        c.drawCircle(cx, cy, r, ring);
        Paint p = text(0xFFFFFFFF, r * 0.85f, true);
        p.setTextAlign(Paint.Align.CENTER);
        String code = t.optString("s", "");
        if (code.length() > 3) code = code.substring(0, 3);
        c.drawText(code, cx, cy + r * 0.3f, p);
    }

    private static void batter(Canvas c, JSONObject b, float x0, float x1, float y, float u) {
        Paint balls = text(GRAY, 17 * u, false);
        balls.setTextAlign(Paint.Align.RIGHT);
        Paint runs = text(INK, 26 * u, true);
        runs.setTextAlign(Paint.Align.RIGHT);
        String bs = String.valueOf(b.optInt("b"));
        String rs = String.valueOf(b.optInt("r"));
        c.drawText(bs, x1, y, balls);
        float rx = x1 - balls.measureText(bs) - 8 * u;
        c.drawText(rs, rx, y, runs);
        Paint name = text(INK, 22 * u, true);
        String nm = (b.optInt("s") == 1 ? "\u25b8 " : "") + b.optString("n", "").toUpperCase();
        float maxW = rx - runs.measureText(rs) - 12 * u - x0;
        c.drawText(fit(name, nm, maxW), x0, y, name);
    }

    private static void bowler(Canvas c, JSONObject s, float x0, float x1, float top, float h, float u) {
        JSONObject bw = s.optJSONObject("bw");
        float y1 = top + h * 0.43f;
        if (bw != null) {
            Paint ov = text(GRAY, 17 * u, false);
            ov.setTextAlign(Paint.Align.RIGHT);
            Paint fig = text(INK, 26 * u, true);
            fig.setTextAlign(Paint.Align.RIGHT);
            String os = bw.optString("ov", "");
            String fs = bw.optInt("w") + "-" + bw.optInt("r");
            c.drawText(os, x1, y1, ov);
            float fx = x1 - ov.measureText(os) - 8 * u;
            c.drawText(fs, fx, y1, fig);
            Paint name = text(INK, 22 * u, true);
            float maxW = fx - fig.measureText(fs) - 12 * u - x0;
            c.drawText(fit(name, bw.optString("n", "").toUpperCase(), maxW), x0, y1, name);
        }
        // balls of the current over
        JSONArray ob = s.optJSONArray("ob");
        int legal = s.optInt("lc", 0);
        float r = 12 * u;
        float cy = top + h * 0.76f;
        float x = x0 + r;
        Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeWidth(2f * u);
        outline.setColor(NAVY);
        Paint lab = text(NAVY, 12 * u, true);
        lab.setTextAlign(Paint.Align.CENTER);
        int n = ob == null ? 0 : ob.length();
        for (int i = 0; i < n; i++) {
            String t = ob.optString(i);
            float w = Math.max(2 * r, lab.measureText(t) + 14 * u);
            if (x + w > x1 + r) break;
            RectF rc = new RectF(x - r, cy - r, x - r + w, cy + r);
            boolean wk = "W".equals(t);
            boolean four = "4".equals(t) || "6".equals(t);
            if (wk || four) {
                c.drawRoundRect(rc, r, r, fill(wk ? RED : BLUE));
                lab.setColor(0xFFFFFFFF);
            } else {
                c.drawRoundRect(rc, r, r, outline);
                lab.setColor(NAVY);
            }
            c.drawText(t, rc.centerX(), cy + 4.2f * u, lab);
            x = rc.right + 5 * u + r;
        }
        for (int i = legal; i < 6; i++) {
            if (x > x1) break;
            c.drawCircle(x, cy, r, outline);
            x += 2 * r + 5 * u;
        }
    }

    private static void center(Canvas c, JSONObject s, RectF pill, float u, float k) {
        JSONObject bt = s.optJSONObject("bt");
        JSONObject bl = s.optJSONObject("bl");
        String teams = (bt == null ? "" : bt.optString("s")) + " v " + (bl == null ? "" : bl.optString("s"));
        String score = s.optInt("r") + "-" + s.optInt("w");
        String overs = s.optString("ov", "");
        Paint pt = text(0xFFFFFFFF, 20 * u * k, false);
        Paint ps = text(0xFFFFFFFF, 36 * u * k, true);
        Paint po = text(0xBBFFFFFF, 19 * u * k, false);
        float gap = 8 * u * k;
        float total = pt.measureText(teams) + gap + ps.measureText(score) + gap + po.measureText(overs);
        float pp = s.optBoolean("pp") ? 30 * u * k : 0;
        float x = pill.centerX() - (total + pp) / 2f;
        float y = pill.top + pill.height() * 0.53f;
        c.drawText(teams, x, y, pt);
        x += pt.measureText(teams) + gap;
        c.drawText(score, x, y, ps);
        x += ps.measureText(score) + gap;
        c.drawText(overs, x, y, po);
        x += po.measureText(overs);
        if (pp > 0) {
            float r = 12 * u * k;
            c.drawCircle(x + gap + r, y - 7 * u * k, r, fill(BLUE));
            Paint pl = text(0xFFFFFFFF, 12 * u * k, true);
            pl.setTextAlign(Paint.Align.CENTER);
            c.drawText("P1", x + gap + r, y - 3 * u * k, pl);
        }
        Paint st = text(0xDDFFFFFF, 14 * u * k, false);
        st.setTextAlign(Paint.Align.CENTER);
        String line = s.optString("st", "").toUpperCase();
        c.drawText(fit(st, line, pill.width() - 36 * u), pill.centerX(), pill.bottom - 12 * u * k, st);
    }

    // ---------- layouts ----------

    private static void land(Canvas c, JSONObject s, int W, int H, float u) {
        float h = 100 * u;
        float mx = 36 * u;
        float bottom = H - 30 * u;
        RectF bar = new RectF(mx, bottom - h, W - mx, bottom);
        c.drawRoundRect(bar, h / 2, h / 2, fill(0xF2FFFFFF));
        logo(c, s.optJSONObject("bt"), bar.left + h / 2, bar.centerY(), h * 0.38f);
        logo(c, s.optJSONObject("bl"), bar.right - h / 2, bar.centerY(), h * 0.38f);
        float x0 = bar.left + h;
        float x1 = bar.right - h;
        float w = x1 - x0;
        JSONArray bm = s.optJSONArray("bm");
        for (int i = 0; i < 2; i++) {
            JSONObject b = bm == null ? null : bm.optJSONObject(i);
            if (b == null) continue;
            float y = bar.top + h * (i == 0 ? 0.43f : 0.82f);
            batter(c, b, x0 + 6 * u, x0 + w * 0.31f - 12 * u, y, u);
        }
        RectF pill = new RectF(x0 + w * 0.31f, bar.top + 6 * u, x0 + w * 0.69f, bar.bottom - 6 * u);
        c.drawRoundRect(pill, pill.height() / 2, pill.height() / 2, fill(NAVY));
        center(c, s, pill, u, 1f);
        bowler(c, s, x0 + w * 0.69f + 14 * u, x1 - 6 * u, bar.top, h, u);
    }

    private static void port(Canvas c, JSONObject s, int W, int H, float u) {
        float mx = 24 * u;
        float pillH = 120 * u;
        float rowH = 150 * u;
        float bottom = H - 70 * u;
        RectF pill = new RectF(mx, bottom - pillH, W - mx, bottom);
        RectF row = new RectF(mx, pill.top - rowH - 10 * u, W - mx, pill.top - 10 * u);
        c.drawRoundRect(row, 40 * u, 40 * u, fill(0xF2FFFFFF));
        c.drawRoundRect(pill, pillH / 2, pillH / 2, fill(NAVY));
        center(c, s, pill, u, 1.1f);
        JSONArray bm = s.optJSONArray("bm");
        for (int i = 0; i < 2; i++) {
            JSONObject b = bm == null ? null : bm.optJSONObject(i);
            if (b == null) continue;
            float y = row.top + rowH * (i == 0 ? 0.40f : 0.76f);
            batter(c, b, row.left + 22 * u, row.centerX() - 14 * u, y, u);
        }
        bowler(c, s, row.centerX() + 14 * u, row.right - 22 * u, row.top, rowH, u);
    }

    private static void result(Canvas c, JSONObject s, int W, int H, float u) {
        float h = 90 * u;
        float mx = Math.max(36 * u, W * 0.08f);
        RectF bar = new RectF(mx, H - 40 * u - h, W - mx, H - 40 * u);
        c.drawRoundRect(bar, h / 2, h / 2, fill(0xF2FFFFFF));
        Paint p = text(INK, 28 * u, true);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText(fit(p, s.optString("res", ""), bar.width() - 40 * u), bar.centerX(), bar.centerY() + 10 * u, p);
    }
}
