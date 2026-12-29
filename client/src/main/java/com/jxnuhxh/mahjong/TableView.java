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

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class TableView extends View {
    private static final int WHITE = 0xfffff5df, GOLD = 0xffffce78, JADE = 0xff68efc6;
    private static final int MUTED = 0xffa6cfca, DARK = 0xff052b30, SEA = 0xff10685d;
    private static final String[] WIND = {"东", "南", "西", "北"};
    private static final String[] SUIT = {"万", "筒", "条"};
    private static final JSONArray EMPTY = new JSONArray();
    private final MainActivity host;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RadialGradient felt = new RadialGradient(640, 300, 850, 0xff167769, 0xff042a31, Shader.TileMode.CLAMP);
    private final List<Hit> hits = new ArrayList<>();
    private JSONObject state;
    private int selected = -1;
    private float scale, dx, dy, startX, startY;
    private Hit pressed;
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
    private float playedX, playedY;

    private record Hit(RectF area, int index, Runnable click) {}

    TableView(MainActivity activity) {
        super(activity);
        host = activity;
        chat = new TableChat(activity, host::chat);
        paint.setTextAlign(Paint.Align.CENTER);
    }

    boolean inRound() {
        JSONObject game = state == null ? null : state.optJSONObject("game");
        return game != null && game.isNull("result");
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
        // 别人点准备时，保留自己正在按下的“再来一局”。
        if (!(wasOver && nowOver)) {
            pressed = null;
            hits.clear();
            changedAt = SystemClock.uptimeMillis();
        }
        landing = false;
        meld = "";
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
                        meld = WIND[turn] + "家  " + (kind.equals("peng") ? "碰" : "杠");
                    }
                }
            }
        }
        state = snapshot;
        waiting = connecting;
        selected = -1;
        sent = false;
        removeCallbacks(tick);
        if (game != null && !nowOver) {
            deadline = SystemClock.elapsedRealtime() + snapshot.optLong("turnMs", 60000);
            seconds = 0;
            countdown();
            if (seconds > 0 && game.optInt("turn") == snapshot.optInt("seat") && meld.isEmpty())
                host.audio.prompt();
        } else chat.updateTurn(false, false, 0);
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
        }
        chat.updateTurn(mine, game.optBoolean("claim"), seconds);
        if (seconds > 0) postDelayed(tick, left - (seconds-1)*1000L);
        invalidate();
    }

    private int riverSize(JSONObject game, int seat) {
        return list(game.optJSONArray("players").optJSONObject(seat), "river").length();
    }

    void message(int seat, String text) {
        if (seat < 0 || seat >= WIND.length) return;
        chat.add(seat, text);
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
                bubbles(c);
            } else score(c, game, result);
            button(c, "聊天", 338, 45, 122, 58, SEA, chat::show);
            button(c, "声音", result == null ? 472 : 180, 45, 106, 58, SEA, host.audio::settings);
            int duration = result != null ? 1240 : 870;
            if (elapsed < duration) postInvalidateOnAnimation();
        }
        if (state != null) {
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
            text(c, "红中赖子麻将", 950, 272, 60, WHITE, true);
            text(c, "四人自摸   ·   红中万能   ·   可碰杠   ·   七对", 950, 336, 22, MUTED, false);
            if (waiting) {
                String hint = host.reconnecting ? "正在重连 " + host.resumeRoom() + "…" : "正在连接牌桌…";
                text(c, hint, 950, 470, 30, JADE, true);
                button(c, "取消", 950, 565, 215, 64, SEA, host::leave);
            } else {
                String room = host.resumeRoom();
                if (!room.isEmpty())
                    button(c, "返回原桌  " + room, 330, 550, 344, 76, GOLD, () -> host.enter(room));
                button(c, "创建房间", 950, 436, 436, 88, GOLD, () -> host.enter(""));
                button(c, "加入房间", 950, 548, 436, 88, JADE, host::askRoom);
            }
            text(c, "有中买四码  ·  无中买六码  ·  一五九和红中算码", 950, 647, 19, MUTED, false);
            return;
        }
        int n = 0;
        JSONArray online = state.optJSONArray("online");
        text(c, "房 间 号", 950, 135, 28, MUTED, true);
        text(c, state.optString("room"), 950, 223, 88, GOLD, true);
        button(c, "复制房号", 950, 328, 238, 72, SEA, () -> host.copyRoom(state.optString("room")));
        for (int i = 0; i < 4; i++) {
            boolean here = online.optBoolean(i);
            if (here) n++;
            int x = 758 + 128*i;
            box(c, x, 465, 102, 118, 20, here ? SEA : 0x99426371);
            if (here) Avatar.draw(c, i, x, 445, 30);
            else text(c, WIND[i], x, 445, 37, MUTED, true);
            String who = i == state.optInt("seat") ? "家 · 我" : "家";
            text(c, here ? WIND[i]+who : "空位", x, 498, 19, here ? JADE : MUTED, false);
        }
        text(c, "等待好友入座   " + n + " / 4", 950, 589, 29, WHITE, true);
        text(c, "满四人自动开局", 950, 642, 22, MUTED, false);
    }

    private void bubbles(Canvas c) {
        for (int i=0; i<4; i++) {
            int seat = (state.optInt("seat")+i)%4;
            if (expires[seat] <= SystemClock.uptimeMillis()) continue;
            float x = i == 1 ? 1156 : i == 3 ? 174 : i == 2 ? 914 : 196;
            float y = i == 0 ? 459 : 133;
            float width = i == 1 || i == 2 ? 222 : 318;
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
        button(c, "房号  " + state.optString("room"), 136, 45, 230, 58, DARK,
                () -> host.copyRoom(state.optString("room")));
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
            text(c, WIND[seat] + (seat == 0 ? "庄" : "") + " · " + info, x+27, y-1, 21, active ? DARK : WHITE, true);
            JSONArray melds = list(p, "melds");
            if (i != 0) {
                for (int k = 0; k < melds.length(); k++) {
                    JSONObject m = melds.optJSONObject(k);
                    float mx = i == 2 ? 785 + 83*k : x + (k%2)*84-42;
                    float my = i == 2 ? 45 : 330 + (k/2)*72;
                    Tiles.draw(c, m.optInt("tile"), mx-34, my-25, 38, 52);
                    text(c, m.optString("type").equals("peng") ? "碰" : "杠", mx+18, my, 22, WHITE, true);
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
            text(c, meld, 640, 293, 38, WHITE, true);
            c.restore();
            flash(c, 640, 295, elapsed-135);
        } else {
            TurnCue.draw(c, relative, claim, hu, state.optInt("left"),
                    turn < 0 ? "" : WIND[turn], elapsed, seconds);
        }
        if (last >= 0 && !hu) {
            String source = WIND[g.optInt("from")] + "家";
            String label = state.optBoolean("auto") ? (landing ? source + "超时代打" : "超时自动过") : source + "打出";
            text(c, label, 292, 540, 22, mine && claim ? GOLD : MUTED, false);
            Tiles.draw(c, last, 373, 510, 44, 59);
        }
        boolean ready = seconds > 0 && (!dealing || elapsed >= 530);
        if (mine && (landing || !meld.isEmpty())) ready &= elapsed >= 270;
        hand(c, g, mine && !claim, ready);
        if (!mine) {
            if (turn < 0) text(c, "等待其他玩家选择", 1090, 540, 23, MUTED, false);
            else if (!state.optJSONArray("online").optBoolean(turn))
                text(c, WIND[turn] + "家离线，超时自动出牌", 1090, 540, 23, MUTED, false);
            return;
        }
        if (!ready) return;
        int right = 1260;
        for (int k = 0; k < moves.length(); k++) {
            JSONObject m = moves.optJSONObject(k);
            String type = m.optString("type");
            int tile = m.optInt("tile");
            String label = switch (type) {
                case "pass" -> "过";
                case "peng" -> "碰 " + name(tile);
                case "gang" -> "杠 " + name(tile);
                case "hu" -> "自摸胡";
                case "anGang" -> "暗杠 " + name(tile);
                case "buGang" -> "补杠 " + name(tile);
                default -> "";
            };
            if (label.isEmpty()) continue;
            int w = label.length() >= 4 ? 158 : 132;
            int color = type.equals("pass") ? DARK : type.equals("hu") || type.equals("gang") ? GOLD : JADE;
            button(c, label, right-w/2f, 535, w, 68, color, () -> send(type, tile));
            right -= w+18;
        }
        if (!claim && selected >= 0) {
            String tile = name(state.optJSONArray("hand").optInt(selected));
            button(c, "打出 " + tile, right-81, 535, 162, 68, hu ? SEA : GOLD, () -> discard(selected));
        } else if (right == 1260 && seconds > 10) {
            text(c, "点选手牌后确认，或上滑打出", 1070, 541, 23, WHITE, false);
        }
        if (seconds <= 10 && right >= 740 && selected < 0) {
            text(c, claim ? "超时将自动过" : "超时将随机出牌", right-120, 536, 24, GOLD, true);
        }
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

    private void hand(Canvas c, JSONObject g, boolean canDiscard, boolean ready) {
        int me = state.optInt("seat");
        JSONArray tiles = list(state, "hand");
        JSONArray melds = list(g.optJSONArray("players").optJSONObject(me), "melds");
        int gap = canDiscard && g.optBoolean("drawn") ? 16 : 0;
        float x = 640 - (tiles.length()*84 + gap + melds.length()*176)/2f;
        for (int k = 0; k < melds.length(); k++) {
            JSONObject m = melds.optJSONObject(k);
            boolean peng = m.optString("type").equals("peng");
            int count = peng ? 3 : 4;
            for (int j = 0; j < count; j++) {
                Tiles.draw(c, m.optInt("tile"), x+j*40, 635, 40, 56);
            }
            String type = peng ? "碰" : m.optString("type").equals("anGang") ? "暗杠" : "杠";
            text(c, type, x+count*20, 610, 22, MUTED, true);
            x += 176;
        }
        for (int k = 0; k < tiles.length(); k++) {
            if (k == tiles.length()-1) x += gap;
            boolean raised = k == selected || (pressed != null && pressed.index == k);
            boolean match = g.optBoolean("claim") && me == g.optInt("turn") && g.optInt("last") == tiles.optInt(k);
            float top = raised ? 578 : match ? 584 : 593;
            if (dealing || (gap > 0 && k == tiles.length()-1)) {
                float t = Math.min(1, Math.max(0, (elapsed-(dealing ? k*24 : 0))/240f));
                top += 138*(1-t)*(1-t) - 9*(float)Math.sin(t*Math.PI);
            }
            if (raised || match) box(c, x+41, top+55, 88, 119, 12, GOLD);
            Tiles.draw(c, tiles.optInt(k), x, top, 82, 111);
            if (canDiscard && ready && top <= 593) {
                int index = k;
                hits.add(new Hit(new RectF(x, raised ? 578 : 593, x+84, selected == k ? 689 : 704), index, () -> {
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

    private void score(Canvas c, JSONObject g, JSONObject r) {
        int winner = r.optInt("winner");
        int me = state.optInt("seat");
        boolean draw = winner < 0;
        String title = draw ? "流局" : (winner == me ? "你" : WIND[winner] + "家") + "自摸胡牌";
        text(c, title, 640, 72, 47, GOLD, true);
        if (draw) {
            text(c, "牌墙已空，本局不计分", 640, 269, 30, MUTED, false);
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
            int shown = 0;
            for (int i = 0; i < codes.length(); i++) {
                int tile = codes.optInt(i);
                float cx = 640 + (i-(codes.length()-1)/2f)*92;
                boolean matched = tile == 27 || tile%9 == 0 || tile%9 == 4 || tile%9 == 8;
                int age = elapsed - 210 - i*110;
                float flip = Math.min(1, Math.max(0, age/190f));
                if (matched && flip > .5f) shown++;
                if (matched && flip == 1) flash(c, cx, 335, age-190);
                c.save();
                c.scale(Math.max(.035f, Math.abs((float)Math.cos(flip*Math.PI))), 1, cx, 335);
                if (matched && flip > .5f) box(c, cx, 335, 76, 99, 12, GOLD);
                Tiles.draw(c, flip < .5f ? -1 : tile, cx-33, 291, 66, 89);
                c.restore();
                if (matched && flip > .5f) text(c, "+1", cx, 401, 21, GOLD, true);
            }
            boolean revealed = elapsed >= 300 + codes.length()*110;
            String summary = "买 " + codes.length() + " 码     中 " + shown + " 码";
            if (revealed) summary += "     每家付 " + (hit+1) + " 分";
            text(c, summary, 640, 254, 26, WHITE, true);
            if (!revealed) return;
        }
        for (int i = 0; i < 4; i++) {
            int value = r.optJSONArray("points").optInt(i);
            int cx = 304+i*224;
            box(c, cx, 491, 204, 116, 20, i == me ? SEA : DARK);
            Avatar.draw(c, i, cx-65, 466, 20);
            text(c, WIND[i] + "家" + (i == me ? " · 我" : ""), cx+15, 466, 22, WHITE, false);
            text(c, (value>0 ? "+" : "") + value, cx, 510, 37, value>0 ? GOLD : MUTED, true);
        }
        int n = 0, online = 0;
        JSONArray ready = state.optJSONArray("ready");
        for (int i = 0; i < 4; i++) {
            if (ready.optBoolean(i)) n++;
            if (state.optJSONArray("online").optBoolean(i)) online++;
        }
        boolean done = ready.optBoolean(me);
        String next = online == 4 ? "再来一局" : "回房等人";
        button(c, done ? "已准备  " + n + "/" + online : next, 640, 627, 330, 82, done ? DARK : GOLD,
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
        sent = false;
    }

    private boolean canWin(JSONArray moves) {
        for (int i=0; i<moves.length(); i++) {
            if (moves.optJSONObject(i).optString("type").equals("hu")) return true;
        }
        return false;
    }

    private void discard(int index) {
        JSONObject before = state;
        for (Hit h : hits) {
            if (h.index == index) {
                playedX = h.area.centerX();
                playedY = h.area.centerY();
            }
        }
        int tile = state.optJSONArray("hand").optInt(index);
        if (canWin(list(state, "moves"))) {
            host.confirmDiscard(() -> {
                if (state != null && before.optInt("rev") == state.optInt("rev")) send("discard", tile);
            });
        } else send("discard", tile);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        float x = (event.getX()-dx)/scale, y = (event.getY()-dy)/scale;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startX = x;
                startY = y;
                for (Hit h : hits) {
                    if (h.area.contains(x, y)) {
                        pressed = h;
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        break;
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
                Hit h = pressed;
                pressed = null;
                if (h == null) selected = -1;
                else if (h.index >= 0 && startY-y > 65) {
                    if (Math.abs(h.area.centerX()-x) <= 42 && startY-y > Math.abs(startX-x)) discard(h.index);
                } else if (h.area.contains(x,y)) h.click.run();
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN:
                pressed = null;
                break;
            default:
                return true;
        }
        invalidate();
        return true;
    }
}
