package com.jxnuhxh.mahjong;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class TableView extends View {
    private static final int WHITE = 0xfffff5df, GOLD = 0xffffce78, JADE = 0xff68efc6;
    private static final int MUTED = 0xffa6cfca, DARK = 0xff052b30, SEA = 0xff10685d;
    private static final String[] WIND = {"东", "南", "西", "北"};
    private static final String[] SUIT = {"万", "筒", "条"};
    private static final int FILL_SECONDS = 3;
    private static final JSONArray EMPTY = new JSONArray();
    private final MainActivity host;
    private final Runnable stopMic;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RadialGradient felt = new RadialGradient(640, 300, 850, 0xff167769, 0xff042a31, Shader.TileMode.CLAMP);
    private final List<Hit> hits = new ArrayList<>();
    private JSONObject state;
    private int selected = -1;
    private boolean expanded;
    private final Runnable toggleWaits = () -> expanded = !expanded;
    private int inserted = -1;
    private long arrangedAt;
    private float scale, dx, dy, startX, startY;
    private final int touchSlop;
    private Hit pressed;
    private int dragging = -1;
    private boolean releaseToPlay, crossed;
    private boolean sent;
    boolean waiting;
    private final TableChat chat;
    private final String[] messages = new String[4];
    private final long[] expires = new long[4];
    private long changedAt;
    private long deadline;
    private int seconds;
    private final Runnable tick = this::countdown;
    private int elapsed;
    private boolean dealing, landing;
    private String meld = "";
    private int newMeld = -1;
    private float playedX, playedY;

    private record Hit(RectF area, int index, Runnable click) {}

    TableView(MainActivity activity) {
        super(activity);
        host = activity;
        stopMic = () -> host.voice.stopMic();
        touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        chat = new TableChat(activity, host::chat);
        paint.setTextAlign(Paint.Align.CENTER);
    }

    boolean inRound() {
        JSONObject game = state == null ? null : state.optJSONObject("game");
        return game != null && game.isNull("result");
    }

    boolean matching() {
        return state != null && state.optBoolean("quick") && state.isNull("game");
    }

    private boolean bot(int seat) {
        return list(state, "bots").optBoolean(seat);
    }

    private int botCount() {
        int n = 0;
        for (int i = 0; i < 4; i++) if (bot(i)) n++;
        return n;
    }

    int voiceSeat() {
        return inRound() && state.optBoolean("voice") && BuildConfig.SERVER_URL.startsWith("wss://")
                ? state.optInt("seat") : -1;
    }

    void show(JSONObject snapshot, boolean connecting) {
        // 其他人换线只更新在线状态，保留正在选的牌和原倒计时。
        if (state != null && snapshot != null && state.optInt("rev") == snapshot.optInt("rev")) {
            state = snapshot;
            invalidate();
            return;
        }
        host.dismissDiscard();
        JSONObject old = state == null ? null : state.optJSONObject("game");
        JSONObject game = snapshot == null ? null : snapshot.optJSONObject("game");
        boolean wasOver = old != null && !old.isNull("result");
        boolean nowOver = game != null && !game.isNull("result");
        dealing = game != null && !host.reconnecting && (old == null || wasOver && !nowOver);
        if (game == null || dealing) {
            host.audio.clear();
            chat.clear();
            java.util.Arrays.fill(expires, 0);
        }
        if (dealing) host.audio.deal();
        if (snapshot != null && snapshot.has("history")) {
            JSONArray history = list(snapshot, "history");
            for (int i=0; i<history.length(); i++) {
                JSONObject msg = history.optJSONObject(i);
                chat.add(msg.optInt("seat"), msg.optString("text"));
            }
        }
        // 别人入座或点准备时，保留正在按下的“取消匹配”或“再来一局”。
        boolean stillMatching = matching() && snapshot != null && game == null;
        boolean stillWaiting = game != null && snapshot.has("waits") && game.optInt("turn") != snapshot.optInt("seat");
        if (!(wasOver && nowOver) && !stillMatching) {
            // 别家出牌时，允许把已经按下的听牌明细点开。
            if (!stillWaiting || pressed == null || pressed.click != toggleWaits) pressed = null;
            hits.clear();
            changedAt = SystemClock.uptimeMillis();
        }
        landing = false;
        meld = "";
        newMeld = -1;
        if (old != null && game != null && !dealing && !wasOver) {
            int from = game.optInt("from");
            landing = game.optInt("last") >= 0 && riverSize(game, from) > riverSize(old, from);
            if (landing) {
                if (snapshot.optBoolean("auto")) {
                    playedX = 640;
                    playedY = 645;
                }
                host.audio.discard(game.optInt("last"));
            }
            if (nowOver && game.optJSONObject("result").optInt("winner") >= 0)
                host.audio.win(list(game.optJSONObject("result"), "codes").length());
            int turn = game.optInt("turn");
            if (turn >= 0) {
                JSONArray a = list(game.optJSONArray("players").optJSONObject(turn), "melds");
                JSONArray b = list(old.optJSONArray("players").optJSONObject(turn), "melds");
                for (int j = 0; j < a.length(); j++) {
                    String kind = a.optJSONObject(j).optString("type");
                    if (j >= b.length() || !kind.equals(b.optJSONObject(j).optString("type"))) {
                        host.audio.meld(kind.equals("peng"));
                        newMeld = j;
                        meld = WIND[turn] + "家  " + meldName(kind);
                    }
                }
            }
        }
        state = snapshot;
        if (!stillWaiting) expanded = false;
        waiting = connecting;
        selected = -1;
        inserted = -1;
        dragging = -1;
        sent = false;
        removeCallbacks(tick);
        if (game != null && !nowOver) {
            deadline = SystemClock.elapsedRealtime() + snapshot.optLong("turnMs", 60000);
            seconds = 0;
            countdown();
            if (seconds > 0 && game.optInt("turn") == snapshot.optInt("seat") && meld.isEmpty())
                host.audio.prompt();
        } else {
            if (matching()) deadline = SystemClock.elapsedRealtime() + snapshot.optLong("fillMs");
            chat.updateTurn(false, false, 0);
            host.audio.updateTurn(-1);
        }
        invalidate();
    }

    private void countdown() {
        long left = Math.max(0, deadline - SystemClock.elapsedRealtime());
        JSONObject game = state.optJSONObject("game");
        boolean mine = game.optInt("turn") == state.optInt("seat");
        int prev = seconds;
        seconds = (int) ((left + 999) / 1000);
        if (mine && prev > 10 && seconds > 0 && seconds <= 10) host.audio.prompt();
        if (seconds == 0) {
            host.dismissDiscard();
            selected = -1;
            pressed = null;
            dragging = -1;
        }
        chat.updateTurn(mine, game.optBoolean("claim"), seconds);
        host.audio.updateTurn(mine ? seconds : -1);
        if (seconds > 0) postDelayed(tick, left - (seconds-1)*1000L);
        invalidate();
    }

    private int riverSize(JSONObject game, int seat) {
        return list(game.optJSONArray("players").optJSONObject(seat), "river").length();
    }

    void message(int seat, String text) {
        if (seat < 0 || seat >= WIND.length) return;
        chat.add(seat, text);
        host.audio.quick(text);
        messages[seat] = text;
        expires[seat] = SystemClock.uptimeMillis() + 3500;
        invalidate();
        postInvalidateDelayed(3510);
    }

    private static JSONArray list(JSONObject o, String key) {
        JSONArray a = o.optJSONArray(key);
        return a == null ? EMPTY : a;
    }

    private static String name(int t) {
        return t == 27 ? "红中" : "一二三四五六七八九".charAt(t % 9) + SUIT[t / 9];
    }

    private static String meldName(String type) {
        return switch (type) {
            case "peng" -> "碰";
            case "gang" -> "明杠";
            case "anGang" -> "暗杠";
            case "buGang" -> "补杠";
            default -> "杠";
        };
    }

    private void highlightMeld(Canvas c, int index, float x, float y, float width, float height) {
        if (index != newMeld || elapsed >= 850) return;
        int alpha = Math.min(188, (850-elapsed) / 2);
        box(c, x+width/2, y+height/2, width+6, height+6, 9, alpha << 24 | (GOLD & 0xffffff));
    }

    private void text(Canvas c, String s, float x, float y, float size, int color, boolean bold) {
        paint.setColor(color);
        paint.setTextSize(size);
        paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        c.drawText(s, x, y - (paint.ascent() + paint.descent()) / 2, paint);
    }

    private void box(Canvas c, float x, float y, float w, float h, float r, int color) {
        paint.setColor(color);
        c.drawRoundRect(x-w/2, y-h/2, x+w/2, y+h/2, r, r, paint);
    }

    private void button(Canvas c, String label, float x, float y, float w, float h, int color, Runnable action) {
        RectF area = new RectF(x-w/2, y-h/2, x+w/2, y+h/2);
        if (action != null) hits.add(new Hit(area, -1, action));
        if (pressed != null && pressed.area.equals(area)) y += 4;
        int ink = color == GOLD || color == JADE ? DARK : WHITE;
        box(c, x, y+4, w, h, 16, 0x55001118);
        box(c, x, y, w, h, 16, color);
        text(c, label, x, y-1, h >= 75 ? 31 : 23, ink, true);
    }

    @Override protected void onDraw(Canvas c) {
        hits.clear();
        c.drawColor(0xff041728);
        scale = Math.min(getWidth()/1280f, getHeight()/720f);
        dx = (getWidth()-1280*scale)/2;
        dy = (getHeight()-720*scale)/2;
        c.save();
        c.translate(dx, dy);
        c.scale(scale, scale);
        JSONObject game = state == null ? null : state.optJSONObject("game");
        if (game == null) {
            Shenzhen.draw(c);
            lobby(c);
            button(c, "声音", 88, 45, 122, 58, SEA, host.audio::settings);
        } else {
            elapsed = (int) (SystemClock.uptimeMillis() - changedAt);
            paint.setShader(felt);
            paint.setAlpha(255);
            c.drawPaint(paint);
            paint.setShader(null);
            JSONObject result = game.optJSONObject("result");
            if (result == null) {
                table(c, game);
                if (voiceSeat() >= 0) microphone(c);
                bubbles(c);
                if (dragging >= 0) drawDrag(c);
            } else score(c, game, result);
            boolean solo = botCount() == 3;
            if (!solo) button(c, "聊天", 338, 45, 122, 58, SEA, chat::show);
            button(c, "声音", result != null ? 180 : solo ? 338 : 472, 45, 106, 58, SEA, host.audio::settings);
            int duration = result != null ? 1240 : 870;
            if (elapsed < duration) postInvalidateOnAnimation();
        }
        if (state != null && !matching()) {
            button(c, inRound() ? "暂离" : "退出", 1200, 45, 112, 58, DARK, host::confirmLeave);
        }
        c.restore();
    }

    private void lobby(Canvas c) {
        text(c, "深 圳 湾    /    S H E N Z H E N", 330, 632, 19, 0xff94d6db, false);
        if (state == null) {
            c.save();
            c.rotate(-15, 875, 148);
            Tiles.draw(c, 13, 824, 86, 98, 133);
            c.restore();
            c.save();
            c.rotate(15, 1025, 148);
            Tiles.draw(c, 20, 978, 86, 98, 133);
            c.restore();
            Tiles.draw(c, 27, 890, 48, 120, 163);
            text(c, host.getTitle().toString(), 950, 272, 64, WHITE, true);
            text(c, "四人自摸   ·   红中万能   ·   可碰杠   ·   七对", 950, 336, 22, MUTED, false);
            if (waiting) {
                String hint = host.reconnecting ? "正在重连 " + host.resumeRoom() + "…" : "正在连接牌桌…";
                text(c, hint, 950, 470, 30, JADE, true);
                button(c, "取消", 950, 565, 215, 64, SEA, host::leave);
            } else {
                String room = host.resumeRoom();
                if (!room.isEmpty())
                    button(c, "返回原桌  " + room, 330, 550, 344, 76, GOLD, () -> host.enter(room));
                button(c, "快速开局", 950, 419, 460, 86, GOLD, host::quick);
                box(c, 950, 490, 370, 40, 20, 0xe7052234);
                text(c, "优先匹配真人  ·  每 " + FILL_SECONDS + " 秒补 1 名 AI", 950, 490, 22, WHITE, false);
                button(c, "创建房间", 830, 564, 220, 78, JADE, () -> host.enter(""));
                button(c, "加入房间", 1070, 564, 220, 78, SEA, host::askRoom);
            }
            text(c, "有中买四码  ·  无中买六码  ·  一五九和红中算码", 950, 638, 19, MUTED, false);
            text(c, "明杠出牌者付 3  ·  暗杠每家 2  ·  补杠每家 1  ·  流局清零", 950, 672, 18, MUTED, false);
            return;
        }
        int n = 0;
        JSONArray online = state.optJSONArray("online");
        if (!matching()) {
            text(c, "房 间 号", 950, 135, 28, MUTED, true);
            text(c, state.optString("room"), 950, 223, 88, GOLD, true);
            button(c, "复制房号", 950, 328, 238, 72, SEA, () -> host.copyCode("房号", state.optString("room")));
        }
        for (int i = 0; i < 4; i++) {
            boolean here = online.optBoolean(i);
            if (here) n++;
            int x = 758 + 128*i;
            box(c, x, 465, 102, 118, 20, here ? SEA : 0x99426371);
            if (here) Avatar.draw(c, i, x, 445, 30);
            else text(c, WIND[i], x, 445, 37, MUTED, true);
            String who = i == state.optInt("seat") ? "家 · 我" : bot(i) ? "家 · AI" : "家";
            text(c, here ? WIND[i]+who : "空位", x, 498, 19, bot(i) ? GOLD : here ? JADE : MUTED, false);
        }
        if (matching()) {
            matchClock(c, n);
            button(c, host.canceling ? "正在取消…" : "取消匹配", 950, 637, 252, 68, SEA, host::cancelMatch);
        } else {
            text(c, "等待好友入座   " + n + " / 4", 950, 589, 29, WHITE, true);
            text(c, "好友房只等真人，满四人自动开局", 950, 642, 22, MUTED, false);
        }
    }

    private void matchClock(Canvas c, int occupied) {
        long left = Math.max(0, deadline - SystemClock.elapsedRealtime());
        int sec = (int) ((left + 999) / 1000);
        text(c, "快速开局", 950, 98, 46, WHITE, true);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(10);
        float step = 360f / FILL_SECONDS;
        for (int i = 0; i < FILL_SECONDS; i++) {
            paint.setColor(i < sec ? JADE : 0x5539bba4);
            c.drawArc(869, 156, 1031, 318, i*step-87, step-6, false, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        text(c, sec > 0 ? sec + " 秒" : "···", 950, 235, 54, GOLD, true);
        text(c, sec > 0 ? "倒计时结束后，1 名 AI 入座" : "正在安排入座", 950, 363, 25, WHITE, true);
        int remaining = sec + FILL_SECONDS * (3 - occupied);
        String eta = remaining > 0 ? "    预计 " + remaining + " 秒后开局" : "";
        text(c, "正在匹配  " + occupied + " / 4" + eta, 950, 564, 24, WHITE, true);
        if (sec > 0) postInvalidateDelayed(left - (sec-1)*1000L);
    }

    private void microphone(Canvas c) {
        boolean live = host.voice.micOn();
        button(c, live ? "   关麦" : "   开麦", 112, 466, 154, 60, live ? 0xffb82922 : SEA,
                live ? stopMic : host.voice::startMic);
        box(c, 76, 461, 12, 20, 6, WHITE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3);
        c.drawArc(65, 451, 87, 476, 0, 180, false, paint);
        c.drawLine(76, 476, 76, 482, paint);
        paint.setStyle(Paint.Style.FILL);
        if (!live) c.drawLine(62, 453, 90, 480, paint);
    }

    private void bubbles(Canvas c) {
        for (int i=0; i<4; i++) {
            int seat = (state.optInt("seat")+i)%4;
            if (expires[seat] <= SystemClock.uptimeMillis()) continue;
            float x = i == 1 ? 1156 : i == 3 ? 174 : i == 2 ? 914 : 196;
            float y = i == 0 ? 459 : 133;
            float width = i == 1 || i == 2 ? 222 : 318;
            if (expanded && i == 2) {
                x = 1056;
                y = 104;
            }
            if (expanded && i == 1) y = 174;
            if (i == 0 && voiceSeat() >= 0) {
                x = expanded ? 270 : 338;
                width = expanded ? 148 : 254;
            } else if (expanded && i == 0) {
                x = 180;
            }
            String s = WIND[seat]+"  "+messages[seat];
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(22);
            int end = paint.breakText(s, true, width-44, null);
            if (end < s.length()) s = s.substring(0, end)+"…";
            box(c, x, y, width, 56, 21, 0xf5fff3ce);
            text(c, s, x, y, 22, DARK, true);
        }
    }

    private void trim(Canvas c) {
        box(c, 640, 673, 2400, 184, 0, 0x57001520);
        box(c, 640, 580, 2400, 2, 0, 0x6683d6ba);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2);
        paint.setColor(0x3378eed0);
        for (int r : new int[]{180, 192, 201}) c.drawCircle(640, 295, r, paint);
        c.save();
        paint.setColor(0x58ffe2a0);
        for (int i = 0; i < 60; i++) {
            c.drawLine(640, 96, 640, i%5 == 0 ? 109 : 101, paint);
            c.rotate(6, 640, 295);
        }
        c.restore();
        paint.setStyle(Paint.Style.FILL);
    }

    private void flash(Canvas c, float x, float y, int age) {
        if (age<0 || age>=210) return;
        float t = age/210f;
        paint.setColor(((int)(210*(1-t)) << 24) | 0xffd579);
        paint.setStrokeWidth(3);
        c.save();
        for (int i = 0; i < 12; i++) {
            c.drawLine(x, y-29-37*t, x, y-41-46*t, paint);
            c.rotate(30, x, y);
        }
        c.restore();
    }

    private void table(Canvas c, JSONObject g) {
        int me = state.optInt("seat"), turn = g.optInt("turn");
        JSONArray moves = list(state, "moves");
        int last = g.optInt("last");
        boolean claim = g.optBoolean("claim");
        boolean mine = turn == me;
        boolean hu = canWin(moves);
        int relative = turn < 0 ? -1 : (turn+4-me)%4;
        trim(c);
        TurnLight.illuminate(c, relative, elapsed);
        if (mine) box(c, 640, 580, 1280, 5, 0, seconds <= 10 ? 0xffff6859 : GOLD);
        if (state.optBoolean("quick")) {
            int n = botCount();
            button(c, n == 0 ? "快速场 · 全真人" : "快速场 · " + n + " 名 AI", 136, 45, 230, 58, DARK, null);
        } else {
            button(c, "房号  " + state.optString("room"), 136, 45, 230, 58, DARK,
                    () -> host.copyCode("房号", state.optString("room")));
        }
        for (int i = 0; i < 4; i++) {
            int seat = (me+i)%4;
            JSONObject p = g.optJSONArray("players").optJSONObject(seat);
            float x = switch (i) { case 1 -> 1174; case 2 -> 640; case 0 -> 112; default -> 106; };
            float y = i == 0 ? 544 : i == 2 ? 44 : 258;
            boolean active = turn == seat;
            if (active && elapsed < 380) {
                float d = 24 * elapsed / 380f;
                box(c, x, y, 166+d*2, 58+d*2, 24+d, (int)(116*(1-elapsed/380f)) << 24 | 0xffd278);
            }
            String info = i == 0 ? "我" : state.optJSONArray("counts").optInt(seat) + " 张";
            if (active && i != 0) info = "出牌";
            boolean offline = !state.optJSONArray("online").optBoolean(seat);
            if (offline) info = "离线";
            if (active) box(c, x, y, 194, 68, 34, 0x66ffca56);
            box(c, x, y, 184, 58, 28, active ? GOLD : offline ? 0xff445258 : DARK);
            Avatar.draw(c, seat, x-62, y, active ? 28 : 24);
            if (bot(seat)) {
                box(c, x-40, y+18, 30, 21, 7, 0xff0c4251);
                text(c, "AI", x-40, y+17, 16, GOLD, true);
            } else if (voiceSeat() >= 0) {
                if (seat != me) hits.add(new Hit(new RectF(x-92, y-30, x+92, y+30), -1,
                        () -> host.voice.mute(seat, WIND[seat])));
                if (host.voice.muted(seat)) {
                    box(c, x-43, y+16, 26, 26, 13, DARK);
                    text(c, "×", x-43, y+15, 22, WHITE, true);
                } else if (host.voice.talking(seat)) {
                    box(c, x-43, y+16, 30, 26, 12, DARK);
                    for (int k = -1; k <= 1; k++) box(c, x-43+k*6, y+16, 4, k == 0 ? 18 : 10, 2, JADE);
                }
            }
            int kong = list(g, "kongPoints").optInt(seat);
            text(c, WIND[seat] + (seat == 0 ? "庄" : "") + " · " + info,
                    x+27, y-(kong == 0 ? 1 : 11), kong == 0 ? 21 : 19, active ? DARK : WHITE, true);
            if (kong != 0) text(c, "杠分 " + signed(kong), x+27, y+12, 17,
                    active ? DARK : kong > 0 ? GOLD : 0xffffb4a5, true);
            JSONArray melds = list(p, "melds");
            if (i != 0) {
                for (int k = 0; k < melds.length(); k++) {
                    JSONObject m = melds.optJSONObject(k);
                    float mx = i == 2 ? 785 + 83*k : x + (k%2)*84-42;
                    float my = i == 2 ? 45 : 330 + (k/2)*72;
                    if (active) highlightMeld(c, k, mx-34, my-25, 38, 52);
                    Tiles.draw(c, m.optInt("tile"), mx-34, my-25, 38, 52);
                    String label = meldName(m.optString("type"));
                    boolean wide = label.length() == 2;
                    text(c, label, mx+(wide ? 27 : 22), my, wide ? 18 : 22, WHITE, true);
                }
            }
            JSONArray river = list(p, "river");
            for (int k = 0; k < river.length(); k++) {
                boolean side = i == 1 || i == 3;
                int cols = side ? 6 : 8;
                int h = i == 0 ? 47 : 50;
                float rx = (side ? (i == 1 ? 814 : 232) : 484) + k%cols*39;
                float ry = (side ? 178 : i == 0 ? 357 : 84) + k/cols*h;
                if (last >= 0 && seat == g.optInt("from") && k == river.length()-1) {
                    if (landing && elapsed < 490) {
                        fly(c, last, i == 0 ? playedX : x, i == 0 ? playedY : y, rx+19, ry+h/2f);
                        continue;
                    }
                    box(c, rx+19, ry+h/2f, 46, h+7, 6, GOLD);
                }
                Tiles.draw(c, river.optInt(k), rx, ry, 38, h);
            }
        }
        if (elapsed < 460 && !meld.isEmpty()) {
            float t = Math.min(1, elapsed/180f);
            float zoom = 1 + .65f*(1-t)*(1-t) - .07f*(float)Math.sin(t*Math.PI);
            c.save();
            c.rotate(-6, 640, 295);
            c.scale(zoom, zoom, 640, 295);
            box(c, 640, 295, 174, 81, 17, GOLD);
            box(c, 640, 295, 166, 73, 14, 0xffac342b);
            text(c, meld, 640, 293, meld.length() > 5 ? 31 : 38, WHITE, true);
            c.restore();
            flash(c, 640, 295, elapsed-135);
        } else {
            String status = turn < 0 && state.optBoolean("quick") ? "···" : bot(turn) ? "AI" : null;
            TurnCue.draw(c, relative, claim, hu, state.optInt("left"),
                    turn < 0 ? "" : WIND[turn], elapsed, seconds, status);
        }
        if (last >= 0 && !hu) {
            String source = WIND[g.optInt("from")] + "家";
            String label = state.optBoolean("auto") ? (landing ? source + "超时代打" : "超时自动过") : source + "打出";
            text(c, label, 292, 540, 22, mine && claim ? GOLD : MUTED, false);
            Tiles.draw(c, last, 373, 510, 44, 59);
        }
        boolean ready = !sent && seconds > 0 && (!dealing || elapsed >= 530);
        if (mine && (landing || !meld.isEmpty())) ready &= elapsed >= 270;
        JSONObject previews = state.optJSONObject("discardWaits");
        hand(c, g, mine && !claim, ready, hu ? null : previews);
        if (!mine) {
            waitBar(c, null, 928);
            if (turn < 0) text(c, "等待其他玩家选择", 1090, 540, 23, MUTED, false);
            else if (!state.optJSONArray("online").optBoolean(turn))
                text(c, WIND[turn] + "家离线，超时自动出牌", 1090, 540, 23, MUTED, false);
            return;
        }
        if (!ready || dragging >= 0) return;
        if (!claim && g.optBoolean("drawn")) {
            if (inserted < 0) button(c, "理牌", 1168, 460, 136, 58, SEA, this::arrange);
            else if (SystemClock.uptimeMillis() - arrangedAt < 500)
                button(c, "已理牌", 1168, 460, 136, 58, DARK, () -> {});
        }
        int right = 1260;
        // 同时可以杠时，自摸按钮也固定在最右侧。
        if (hu) {
            button(c, "自摸胡", right-66, 535, 132, 68, GOLD, () -> send("hu", 0));
            right -= 150;
        }
        for (int k = 0; k < moves.length(); k++) {
            JSONObject m = moves.optJSONObject(k);
            String type = m.optString("type");
            int tile = m.optInt("tile");
            String label = switch (type) {
                case "pass" -> "过";
                case "peng" -> "碰 " + name(tile);
                case "gang" -> "明杠 " + name(tile);
                case "anGang" -> "暗杠 " + name(tile);
                case "buGang" -> "补杠 " + name(tile);
                default -> "";
            };
            if (label.isEmpty()) continue;
            int w = label.length() >= 4 ? 158 : 132;
            int color = type.equals("pass") ? DARK : type.equals("gang") ? GOLD : JADE;
            button(c, label, right-w/2f, 535, w, 68, color, () -> send(type, tile));
            right -= w+18;
        }
        if (!claim && selected >= 0) {
            String tile = name(state.optJSONArray("hand").optInt(selected));
            button(c, "打出 " + tile, right-81, 535, 162, 68, hu ? SEA : GOLD, () -> discard(selected));
            right -= 180;
        }
        boolean hint = (!hu || selected >= 0) && waitBar(c, previews, right);
        if (!hint && right == 1260 && seconds > 10) {
            text(c, "上拖松手出牌，拉回取消", 1090, 541, 23, WHITE, false);
        }
        if (seconds <= 10 && right >= 740 && selected < 0 && (!hint || right >= 1140)) {
            text(c, claim ? "超时将自动过" : "超时将随机出牌", right-120, 536, 24, GOLD, true);
        }
    }

    private boolean waitBar(Canvas c, JSONObject previews, int right) {
        JSONArray waits = list(state, "waits");
        String title = "已听牌";
        if (previews != null) {
            JSONArray hand = state.optJSONArray("hand");
            int index = pressed != null && pressed.index >= 0 ? pressed.index : selected;
            boolean previewDraw = index < 0 && state.optJSONObject("game").optBoolean("drawn");
            if (previewDraw) index = hand.length()-1;
            int tile = hand.optInt(index, -1);
            waits = list(previews, String.valueOf(tile));
            if (waits.length() == 0) {
                String tip = index >= 0 && !previewDraw ? "打出" + name(tile) + "后不听牌" : "点「听」查看可胡的牌";
                if (right >= 736) text(c, tip, 582, 540, 22, MUTED, false);
                return true;
            }
            title = (previewDraw ? "若打" : "打") + name(tile);
        }
        int n = waits.length();
        if (n == 0) return false;
        if (expanded) waitDetails(c, title, waits);
        int slots = Math.min(7, (right-580)/44);
        if (slots < 1) {
            button(c, expanded ? "收起" : "听 " + n + " 种", right-56, 535, 112, 64, JADE, toggleWaits);
            return true;
        }
        int shown = Math.min(n, slots), width = 144 + 44*shown;
        int left = Math.max(430, 640-width/2);
        if (left+width > right) left = right-width;
        box(c, left+width/2f, 537, width, 66, 18, expanded ? GOLD : JADE);
        box(c, left+width/2f, 537, width-4, 62, 16, DARK);
        text(c, title, left+44, 525, title.length() > 3 ? 19 : 21, GOLD, true);
        text(c, (previews == null ? "共 " : "听 ") + n + " 种", left+44, 550, 18, WHITE, false);
        for (int i = 0; i < shown; i++)
            Tiles.draw(c, waits.optInt(i), left+88+i*44, 510, 40, 54);
        if (!expanded && shown < n) {
            text(c, "+" + (n-shown), left+width-31, 525, 20, JADE, true);
            text(c, "展开", left+width-31, 550, 18, JADE, false);
        } else text(c, expanded ? "收起" : "详情", left+width-31, 537, 19, JADE, true);
        hits.add(new Hit(new RectF(left, 500, left+width, 575), -1, toggleWaits));
        return true;
    }

    private void waitDetails(Canvas c, String title, JSONArray waits) {
        int n = waits.length(), cols = Math.min(n, 7);
        int top = 494-54-90*((n+cols-1)/cols), width = Math.max(338, cols*78+32);
        box(c, 640, (top+494)/2f, width, 494-top, 20, SEA);
        box(c, 640, (top+494)/2f, width-4, 490-top, 18, DARK);
        text(c, title + "  ·  自摸可胡 " + n + " 种", n > cols ? 502 : 640, top+26, 22, GOLD, true);
        // 多行明细会盖住桌心，在同一行保留回合、余牌和倒计时。
        if (n > cols) {
            JSONObject g = state.optJSONObject("game");
            int turn = g.optInt("turn");
            boolean mine = turn == state.optInt("seat"), urgent = mine && seconds <= 10;
            String action = turn < 0 ? "等待碰杠" : WIND[turn] + "家出牌";
            if (mine) {
                action = g.optBoolean("claim") ? "你选牌" : canWin(list(state, "moves")) ? "可自摸" : "你出牌";
                action += " · " + seconds + " 秒";
            }
            text(c, "余 " + state.optInt("left") + " 张", 682, top+26, 19, MUTED, false);
            box(c, 824, top+27, 178, 36, 13, urgent ? 0xffb82220 : mine ? GOLD : SEA);
            text(c, action, 824, top+26, 21, mine && !urgent ? DARK : WHITE, true);
        }
        for (int i = 0; i < n; i++) {
            int tile = waits.optInt(i);
            int rowSize = Math.min(cols, n-i+i%cols);
            float x = 640 + (i%cols - (rowSize-1)/2f)*78;
            int y = top+50+(i/cols)*90;
            Tiles.draw(c, tile, x-23, y, 46, 62);
            text(c, name(tile), x, y+74, 19, WHITE, true);
        }
        hits.add(new Hit(new RectF(640-width/2f, top, 640+width/2f, 494), -1, toggleWaits));
    }

    private void fly(Canvas c, int tile, float x, float y, float tx, float ty) {
        float t = Math.min(1, elapsed/270f);
        float bounce = Math.min(1, Math.max(0, (elapsed-270)/132f));
        // 前段沿抛物线移动，着桌后只保留一次很小的回弹。
        for (int i = 5; i >= 0; i--) {
            float u = Math.max(0, t-i*.048f);
            float p = 1-(1-u)*(1-u);
            float cx = x+(tx-x)*p;
            float cy = y+(ty-y)*p - 246*u*(1-u) - 9*(float)Math.sin(bounce*Math.PI);
            // 对家的牌从头像下沿飞入，避开顶栏和屏幕边缘。
            if (y < 84) cy = 140 + (ty-140)*u + 20*u*(1-u) - 2*(float)Math.sin(bounce*Math.PI);
            if (i > 0) {
                if (t < 1) box(c, cx, cy, 37-4*i, 43-5*i, 14, (82-i*14) << 24 | 0xffcc6b);
                continue;
            }
            float size = 1 + (1-t)*.85f;
            c.save();
            c.translate(cx, cy);
            c.rotate((tx < x ? -1 : 1)*13*(float)Math.sin(t*Math.PI));
            c.scale(size, size);
            box(c, 0, 0, 46, 57, 6, GOLD);
            Tiles.draw(c, tile, -19, -25, 38, 50);
            c.restore();
        }
        flash(c, tx, ty, elapsed-264);
    }

    private void arrange() {
        JSONArray tiles = list(state, "hand");
        int last = tiles.length() - 1;
        inserted = last;
        while (inserted > 0 && tiles.optInt(inserted-1) > tiles.optInt(last)) inserted--;
        arrangedAt = SystemClock.uptimeMillis();
        host.audio.select();
        invalidate();
    }

    private void hand(Canvas c, JSONObject g, boolean canDiscard, boolean ready, JSONObject previews) {
        int me = state.optInt("seat");
        JSONArray tiles = list(state, "hand");
        JSONArray melds = list(g.optJSONArray("players").optJSONObject(me), "melds");
        int gap = canDiscard && g.optBoolean("drawn") && inserted < 0 ? 16 : 0;
        float x = 640 - (tiles.length()*84 + gap + melds.length()*176)/2f;
        for (int k = 0; k < melds.length(); k++) {
            JSONObject m = melds.optJSONObject(k);
            boolean peng = m.optString("type").equals("peng");
            int count = peng ? 3 : 4;
            if (canDiscard) highlightMeld(c, k, x, 635, count*40, 56);
            for (int j = 0; j < count; j++) {
                Tiles.draw(c, m.optInt("tile"), x+j*40, 635, 40, 56);
            }
            String type = meldName(m.optString("type"));
            text(c, type, x+count*20, 610, 22, MUTED, true);
            x += 176;
        }
        for (int slot = 0; slot < tiles.length(); slot++) {
            if (slot == tiles.length()-1) x += gap;
            // 只改变显示顺序，点选、拖牌和提交始终用原来的手牌下标。
            int k = inserted < 0 || slot < inserted ? slot : slot == inserted ? tiles.length()-1 : slot-1;
            if (k == dragging) {
                box(c, x+41, 648, 80, 110, 10, 0x6f001719);
                box(c, x+41, 697, 48, 4, 2, GOLD);
                x += 84;
                continue;
            }
            boolean raised = (dragging < 0 && k == selected) || (pressed != null && pressed.index == k);
            boolean match = g.optBoolean("claim") && me == g.optInt("turn") && g.optInt("last") == tiles.optInt(k);
            float top = raised ? 578 : match ? 584 : 593;
            if (dealing || (gap > 0 && k == tiles.length()-1)) {
                float t = Math.min(1, Math.max(0, (elapsed-(dealing ? k*24 : 0))/240f));
                top += 138*(1-t)*(1-t) - 9*(float)Math.sin(t*Math.PI);
            }
            if (slot == inserted) {
                long age = SystemClock.uptimeMillis() - arrangedAt;
                if (age < 840) {
                    int alpha = (int) Math.min(255, (840-age)*255/400);
                    box(c, x+41, top+55, 90, 124, 13, alpha << 24 | (JADE & 0xffffff));
                    postInvalidateOnAnimation();
                }
            }
            if (raised || match) box(c, x+41, top+55, 88, 119, 12, GOLD);
            Tiles.draw(c, tiles.optInt(k), x, top, 82, 111);
            int kinds = previews == null ? 0 : list(previews, String.valueOf(tiles.optInt(k))).length();
            if (kinds > 0) {
                box(c, x+41, top+110, 54, 25, 11, DARK);
                box(c, x+41, top+110, 50, 22, 10, raised ? GOLD : JADE);
                text(c, "听 " + kinds, x+41, top+109, 17, DARK, true);
            }
            if (canDiscard && ready && top <= 593) {
                int index = k;
                hits.add(new Hit(new RectF(x, raised ? 578 : 593, x+84, kinds > 0 ? 718 : 704), index, () -> {
                    if (selected == index) discard(index);
                    else {
                        selected = index;
                        host.audio.select();
                    }
                }));
            }
            x += 84;
        }
    }

    private static String signed(int value) {
        return (value > 0 ? "+" : "") + value;
    }

    private void score(Canvas c, JSONObject g, JSONObject r) {
        int winner = r.optInt("winner");
        int me = state.optInt("seat");
        boolean draw = winner < 0;
        String title = draw ? "流局" : (winner == me ? "你" : WIND[winner] + "家" + (bot(winner) ? " AI " : "")) + "自摸胡牌";
        text(c, title, 640, 72, 47, GOLD, true);
        if (draw) {
            text(c, "牌墙已空，本局不计分，杠分已清零", 640, 269, 30, MUTED, false);
        } else {
            JSONArray hand = list(r, "hand");
            JSONArray melds = list(g.optJSONArray("players").optJSONObject(winner), "melds");
            float x = 640-(hand.length()*56+melds.length()*202)/2f;
            for (int j = 0; j < melds.length(); j++) {
                JSONObject m = melds.optJSONObject(j);
                int n = m.optString("type").equals("peng") ? 3 : 4;
                for (int k = 0; k < n; k++) Tiles.draw(c, m.optInt("tile"), x+47*k, 144, 46, 63);
                x += 202;
            }
            for (int j = 0; j < hand.length(); j++)
                Tiles.draw(c, hand.optInt(j), x+56*j, 132, 55, 75);
            JSONArray codes = list(r, "codes");
            int hit = r.optInt("hits");
            for (int i = 0; i < codes.length(); i++) {
                int tile = codes.optInt(i);
                float cx = 640 + (i-(codes.length()-1)/2f)*92;
                boolean matched = tile == 27 || tile%9 == 0 || tile%9 == 4 || tile%9 == 8;
                int age = elapsed - 210 - i*110;
                float flip = Math.min(1, Math.max(0, age/190f));
                boolean showHit = matched && flip == 1;
                if (showHit) flash(c, cx, 335, age-190);
                c.save();
                c.scale(Math.max(.035f, Math.abs((float)Math.cos(flip*Math.PI))), 1, cx, 335);
                if (showHit) box(c, cx, 335, 76, 99, 12, GOLD);
                Tiles.draw(c, flip < .5f ? -1 : tile, cx-33, 291, 66, 89);
                c.restore();
                if (showHit) text(c, "+1", cx, 401, 21, GOLD, true);
            }
            boolean revealed = elapsed >= 300 + codes.length()*110;
            String summary = "买 " + codes.length() + " 码     " +
                    (revealed ? "中 " + hit + " 码     自摸每家付 " + (hit+1) + " 分" : "正在翻码…");
            text(c, summary, 640, 254, 26, WHITE, true);
            if (!revealed) return;
        }
        for (int i = 0; i < 4; i++) {
            int value = r.optJSONArray("points").optInt(i);
            int kong = list(g, "kongPoints").optInt(i);
            int cx = 304+i*224;
            box(c, cx, 500, 204, 144, 20, i == me ? SEA : DARK);
            Avatar.draw(c, i, cx-65, 458, 20);
            text(c, WIND[i] + "家" + (i == me ? " · 我" : bot(i) ? " · AI" : ""), cx+15, 458, 22, WHITE, false);
            text(c, signed(value), cx, 502, 37, value>0 ? GOLD : MUTED, true);
            if (!draw) text(c, "自摸 " + signed(value-kong) + "   杠分 " + signed(kong), cx, 545, 19, WHITE, false);
        }
        int n = 0, online = 0;
        JSONArray ready = state.optJSONArray("ready");
        for (int i = 0; i < 4; i++) {
            if (ready.optBoolean(i)) n++;
            if (state.optJSONArray("online").optBoolean(i)) online++;
        }
        boolean done = ready.optBoolean(me);
        String next = online == 4 ? "再来一局" : state.optBoolean("quick") ? "继续匹配" : "回房等人";
        String roundId = state.optString("roundId");
        boolean hasId = roundId.length() == 16;
        if (hasId) {
            button(c, "牌局编号  " + roundId + "   复制", 416, 627, 428, 72, SEA,
                    () -> host.copyCode("牌局编号", roundId));
        }
        button(c, done ? "已准备  " + n + "/" + online : next, hasId ? 864 : 640, 627, hasId ? 428 : 330, 82, done ? DARK : GOLD,
                done ? null : () -> send("ready", 0));
    }

    private void send(String type, int tile) {
        if (sent || seconds == 0 && !type.equals("ready")) return;
        sent = true;
        JSONObject before = state;
        host.play(type, tile, before.optInt("rev"));
        postDelayed(() -> {
            if (sent && before == state) host.toast("网络较慢，正在等待牌桌响应");
        }, 3000);
    }

    void unlock() {
        if (!sent) return;
        dragging = -1;
        sent = false;
        invalidate();
    }

    private boolean canWin(JSONArray moves) {
        for (int i=0; i<moves.length(); i++) {
            if (moves.optJSONObject(i).optString("type").equals("hu")) return true;
        }
        return false;
    }

    private void discard(int index) {
        if (sent || seconds <= 0) return;
        JSONObject before = state;
        int tile = state.optJSONArray("hand").optInt(index);
        if (index == dragging) {
            send("discard", tile);
            return;
        }
        for (Hit h : hits) {
            if (h.index == index) {
                playedX = h.area.centerX();
                playedY = h.area.centerY();
            }
        }
        if (canWin(list(state, "moves"))) {
            host.confirmDiscard(name(tile), () -> {
                if (state != null && before.optInt("rev") == state.optInt("rev")) send("discard", tile);
            });
        } else send("discard", tile);
    }

    // 锁定按下的牌。越过触摸容差后，即使拉回原位也不能当成第二次点击。
    private void drag(float x, float y) {
        float across = x-startX, up = startY-y;
        if (dragging < 0 && (across*across + up*up)*scale*scale <= touchSlop*touchSlop) return;
        dragging = pressed.index;
        boolean play = up >= 56 && up >= Math.abs(across);
        if (play && !releaseToPlay) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        crossed |= play;
        releaseToPlay = play;
        playedX = Math.max(52, Math.min(1228, pressed.area.centerX()+across));
        playedY = Math.max(200, Math.min(622, pressed.area.centerY()-up-44));
    }

    private void drawDrag(Canvas c) {
        int tile = state.optJSONArray("hand").optInt(dragging);
        boolean hu = canWin(list(state, "moves"));
        int color = !releaseToPlay ? MUTED : hu ? 0xffff655a : GOLD;
        box(c, playedX, playedY+7, 108, 146, 16, 0x68001118);
        box(c, playedX, playedY, 102, 136, 13, color);
        Tiles.draw(c, tile, playedX-47, playedY-63, 94, 127);
        if (sent) return;
        String hint = !releaseToPlay ? "松手取消" : hu ? "松手放弃自摸" : "松手打出 " + name(tile);
        JSONObject previews = state.optJSONObject("discardWaits");
        if (releaseToPlay && !hu && previews != null) {
            int kinds = list(previews, String.valueOf(tile)).length();
            hint = kinds > 0 ? "松手打出 · 听 " + kinds + " 种" : "松手打出 · 不听牌";
        }
        // 牌拖进桌面后把提示移回操作区，避免盖住倒计时或其他玩家。
        float x = Math.max(122, Math.min(1158, playedX)), y = playedY-95;
        if (y < 375) {
            x = Math.abs(playedX-640) < 165 ? 950 : 640;
            y = 536;
        }
        boolean coversClock = Math.abs(playedX-737) < 96 && Math.abs(playedY-317) < 94;
        if (coversClock) hint += "  ·  " + seconds + " 秒";
        box(c, x, y, coversClock ? 348 : 236, 44, 22, hu && releaseToPlay ? 0xffbd2924 : DARK);
        text(c, hint, x, y-1, 24, hu && releaseToPlay ? WHITE : color, true);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        float x = (event.getX()-dx)/scale, y = (event.getY()-dy)/scale;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = null;
                releaseToPlay = crossed = false;
                startX = x;
                startY = y;
                for (Hit h : hits) {
                    if (h.area.contains(x, y)) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        // 关麦立即执行，避免按下后恰逢换人出牌而丢掉抬手事件。
                        pressed = h;
                        if (h.click == stopMic) stopMic.run();
                        break;
                    }
                }
                if (pressed == null || pressed.click != toggleWaits) expanded = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (pressed == null || pressed.index < 0 || sent) return true;
                drag(x, y);
                break;
            case MotionEvent.ACTION_UP:
                Hit h = pressed;
                // 快划可能丢中间帧。仅明显上划可在松手时补判，拉回和临界抖动均取消。
                if (h != null && h.index >= 0 && !sent && (dragging < 0 || releaseToPlay || !crossed && startY-y >= 84))
                    drag(x, y);
                pressed = null;
                if (h == null) selected = -1;
                else if (h.index >= 0 && dragging >= 0 && !sent) {
                    if (releaseToPlay) discard(dragging);
                    else dragging = -1;
                } else if (h.click != stopMic && h.area.contains(x,y)) h.click.run();
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN:
                pressed = null;
                if (!sent) dragging = -1;
                break;
            default:
                return true;
        }
        invalidate();
        return true;
    }
}
