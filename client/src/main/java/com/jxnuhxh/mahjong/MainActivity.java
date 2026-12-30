package com.jxnuhxh.mahjong;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

public final class MainActivity extends Activity {
    private static final String QUICK = "快速场";
    private final OkHttpClient http = new OkHttpClient.Builder().pingInterval(15, TimeUnit.SECONDS).build();
    private WebSocket socket;
    private WebSocket micRequest;
    private TableView table;
    private AlertDialog discardDialog;
    private SharedPreferences savedSeat;
    private int failures;
    boolean reconnecting;
    boolean canceling;
    private final Runnable retry = () -> enter(resumeRoom());
    GameAudio audio;
    TableVoice voice;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        savedSeat = getSharedPreferences("seat", MODE_PRIVATE);
        audio = new GameAudio(this);
        table = new TableView(this);
        voice = new TableVoice(this, table);
        setContentView(table);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::back);
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    void askRoom() {
        RoomCode.show(this, this::enter);
    }

    String resumeRoom() {
        return savedSeat.contains("match") ? QUICK : savedSeat.getString("room", "");
    }

    void enter(String room) {
        connect(room, false);
    }

    void quick() {
        connect(QUICK, true);
    }

    private void connect(String room, boolean quick) {
        if (socket != null) return;
        boolean matching = QUICK.equals(room);
        reconnecting = !quick && !room.isEmpty() && room.equals(resumeRoom());
        String token = reconnecting ? savedSeat.getString(matching ? "match" : "token", "") : "";
        table.show(null, true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Request request = new Request.Builder().url(BuildConfig.SERVER_URL).build();
        socket = http.newWebSocket(request, new WebSocketListener() {
            @Override public void onOpen(WebSocket ws, Response response) {
                if (quick) {
                    // 第四位可能还没收到房号就断线。先保存本次凭证，取消时仍可返回原桌。
                    runOnUiThread(() -> {
                        if (ws != socket) return;
                        String key = UUID.randomUUID().toString().replace("-", "");
                        savedSeat.edit().putString("match", key).apply();
                        send("{\"type\":\"quick\",\"token\":" + JSONObject.quote(key) + "}");
                    });
                } else if (!token.isEmpty()) {
                    ws.send("{\"type\":\"resume\",\"room\":" + JSONObject.quote(matching ? "" : room)
                            + ",\"token\":" + JSONObject.quote(token) + "}");
                } else ws.send(room.isEmpty() ? "{\"type\":\"create\"}" :
                        "{\"type\":\"join\",\"room\":" + JSONObject.quote(room) + "}");
            }

            @Override public void onMessage(WebSocket ws, ByteString data) {
                voice.receive(ws, data);
            }

            @Override public void onMessage(WebSocket ws, String text) {
                runOnUiThread(() -> {
                    if (ws != socket) return;
                    try {
                        JSONObject state = new JSONObject(text);
                        if ("canceled".equals(state.optString("type"))) {
                            savedSeat.edit().remove("match").apply();
                            leave();
                        } else if ("chat".equals(state.optString("type"))) {
                            table.message(state.getInt("seat"), state.getString("text"));
                        } else if (state.has("error")) {
                            if (table.waiting) {
                                if (matching) savedSeat.edit().remove("match").apply();
                                else if (reconnecting) savedSeat.edit().clear().apply();
                                leave();
                            } else if ("cancel".equals(state.optString("request"))) canceling = false;
                            else if (!"chat".equals(state.optString("request"))) table.unlock();
                            toast(state.optString("error"));
                        } else {
                            String key = state.optString("token");
                            if (!key.isEmpty() && state.isNull("game")) {
                                if (!key.equals(savedSeat.getString("match", "")))
                                    savedSeat.edit().putString("match", key).apply();
                            } else if (!key.isEmpty() && !key.equals(savedSeat.getString("token", ""))) {
                                savedSeat.edit().clear().putString("room", state.getString("room")).putString("token", key).apply();
                            } else if (key.isEmpty() && state.getString("room").equals(resumeRoom())) {
                                savedSeat.edit().clear().apply();
                            }
                            table.show(state, false);
                            if (!table.matching()) canceling = false;
                            syncVoice();
                            reconnecting = false;
                            failures = 0;
                        }
                    } catch (JSONException e) {
                        leave();
                        toast("牌局数据异常，请重新进房");
                    }
                });
            }

            @Override public void onFailure(WebSocket ws, Throwable error, Response response) {
                disconnected(ws);
            }

            @Override public void onClosing(WebSocket ws, int code, String reason) {
                disconnected(ws);
            }
        });
    }

    private void disconnected(WebSocket ws) {
        runOnUiThread(() -> {
            if (ws == socket) {
                micRequest = null;
                voice.connect(null, -1, false);
                ws.cancel();
                socket = null;
                if (reconnecting || savedSeat.contains("match") || table.inRound() && !resumeRoom().isEmpty()) {
                    reconnecting = true;
                    table.show(null, true);
                    table.postDelayed(retry, 1000L << Math.min(3, failures++));
                } else {
                    leave();
                    toast("连接已断开，请检查网络后重新进房");
                }
            }
        });
    }

    void play(String type, int tile, int rev) {
        send("{\"type\":" + JSONObject.quote(type) + ",\"tile\":" + tile + ",\"rev\":" + rev + "}");
    }

    void chat(String text) {
        send("{\"type\":\"chat\",\"text\":" + JSONObject.quote(text) + "}");
    }

    private void send(String data) {
        if (socket != null && !socket.send(data)) disconnected(socket);
    }

    void confirmDiscard(String tile, Runnable discard) {
        discardDialog = new AlertDialog.Builder(this).setTitle("可以自摸，仍要打出" + tile + "？")
                .setNegativeButton("返回", null).setPositiveButton("继续出牌", (d, i) -> discard.run()).show();
    }

    void dismissDiscard() {
        if (discardDialog != null) discardDialog.dismiss();
        discardDialog = null;
    }

    void confirmLeave() {
        boolean active = table.inRound();
        new AlertDialog.Builder(this).setTitle(active ? "暂时离开牌桌？" : "退出房间？")
                .setMessage(active ? "本局继续，座位保留到结算。超时会随机出牌或自动过，可从大厅返回。"
                        : "退出后座位将让给其他玩家。")
                .setNegativeButton(active ? "留在牌桌" : "取消", null)
                .setPositiveButton(active ? "暂时离开" : "退出", (d, i) -> leave()).show();
    }

    void copyCode(String label, String code) {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(label, code));
        if (Build.VERSION.SDK_INT < 33) toast("已复制" + label);
    }

    void cancelMatch() {
        if (canceling || !table.matching()) return;
        canceling = true;
        send("{\"type\":\"cancel\"}");
        table.invalidate();
    }

    private void back() {
        if (table.matching()) cancelMatch();
        else if (table.waiting) leave();
        else if (socket == null) finish();
        else confirmLeave();
    }

    @Override public void onBackPressed() {
        back();
    }

    void leave() {
        micRequest = null;
        voice.reset();
        table.removeCallbacks(retry);
        reconnecting = false;
        canceling = false;
        failures = 0;
        if (socket != null) socket.cancel();
        socket = null;
        table.show(null, false);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    void askMic() {
        micRequest = socket;
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != 1 || micRequest == null) return;
        WebSocket requested = micRequest;
        micRequest = null;
        if (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED) {
            toast("未开启麦克风，仍可以听同桌说话");
            return;
        }
        // 权限对话框收起后 Activity 才恢复音频焦点。换桌、掉线后不自动开麦。
        table.post(() -> {
            if (socket == requested && table.voiceSeat() >= 0 && audio.focused() && !voice.micOn())
                voice.startMic();
        });
    }

    void syncVoice() {
        int seat = table.voiceSeat();
        if (seat < 0) {
            micRequest = null;
            voice.reset();
        } else voice.connect(audio.focused() ? socket : null, seat, audio.on("listen"));
    }

    @Override protected void onResume() {
        super.onResume();
        audio.activate(true);
    }

    @Override protected void onPause() {
        audio.activate(false);
        super.onPause();
    }

    @Override protected void onDestroy() {
        leave();
        audio.release();
        super.onDestroy();
    }
}
