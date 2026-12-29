package com.jxnuhxh.mahjong;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

public final class MainActivity extends Activity {
    private final OkHttpClient http = new OkHttpClient.Builder().pingInterval(15, TimeUnit.SECONDS).build();
    private WebSocket socket;
    private TableView table;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        table = new TableView(this);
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

    void enter(String room) {
        if (socket != null) return;
        table.show(null, true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Request request = new Request.Builder().url(BuildConfig.SERVER_URL).build();
        socket = http.newWebSocket(request, new WebSocketListener() {
            @Override public void onOpen(WebSocket ws, Response response) {
                ws.send(room.isEmpty() ? "{\"type\":\"create\"}" :
                        "{\"type\":\"join\",\"room\":" + JSONObject.quote(room) + "}");
            }

            @Override public void onMessage(WebSocket ws, String text) {
                runOnUiThread(() -> {
                    if (ws != socket) return;
                    try {
                        JSONObject state = new JSONObject(text);
                        if ("chat".equals(state.optString("type"))) {
                            table.message(state.getInt("seat"), state.getString("text"));
                        } else if (state.has("error")) {
                            if (table.waiting) leave();
                            else table.unlock();
                            toast(state.optString("error"));
                        } else {
                            table.show(state, false);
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
                leave();
                toast("连接已断开，请检查网络后重新进房");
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

    void confirmDiscard(Runnable discard) {
        new AlertDialog.Builder(this).setTitle("可以自摸，仍要打出这张牌？")
                .setNegativeButton("返回", null).setPositiveButton("继续出牌", (d, i) -> discard.run()).show();
    }

    void confirmLeave() {
        new AlertDialog.Builder(this).setTitle("退出房间？")
                .setMessage("离开后本局结束，其他玩家将返回房间等待。")
                .setNegativeButton("取消", null).setPositiveButton("退出", (d, i) -> leave()).show();
    }

    void copyRoom(String room) {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("房号", room));
        if (Build.VERSION.SDK_INT < 33) toast("已复制房号");
    }

    private void back() {
        if (socket == null) finish();
        else if (table.waiting) leave();
        else confirmLeave();
    }

    @Override public void onBackPressed() {
        back();
    }

    void leave() {
        if (socket != null) socket.cancel();
        socket = null;
        table.show(null, false);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    @Override protected void onDestroy() {
        leave();
        super.onDestroy();
    }
}
