package com.jxnuhxh.mahjong;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.text.SpannableString;
import android.text.style.ImageSpan;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

import java.util.function.Consumer;

final class TableChat {
    static final String[] QUICK = {"快点出牌", "碰个好牌", "打得漂亮", "稍等一下"};
    private static final int WHITE = 0xfffff5df, GOLD = 0xffffce78, DARK = 0xff052b30;
    private final Dialog dialog;
    private final LinearLayout panel;
    private final TextView title, log;
    private final Button compactBack;
    private final EditText input;

    TableChat(Activity activity, Consumer<String> send) {
        dialog = new Dialog(activity, android.R.style.Theme_Material_Dialog_NoActionBar);
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(DARK);
        bg.setCornerRadius(dp(18));
        window.setBackgroundDrawable(bg);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setFocusableInTouchMode(true);
        panel.setPadding(dp(12), dp(6), dp(12), dp(6));
        dialog.setContentView(panel);

        LinearLayout header = new LinearLayout(activity);
        title = new TextView(activity);
        title.setText("本局聊天");
        title.setTextSize(18);
        title.setTextColor(GOLD);
        title.setSingleLine();
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(6), 0, 0, 0);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
        header.addView(button("返回牌桌", false, dialog::dismiss), dp(94), -1);
        panel.addView(header, -1, dp(44));

        log = new TextView(activity);
        log.setTextColor(WHITE);
        log.setHint("本局还没有消息");
        log.setHintTextColor(0xffa6cfca);
        log.setTextSize(16);
        log.setLineSpacing(dp(4), 1);
        ScrollView history = new ScrollView(activity) {
            @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                int previousHeight = log.getHeight();
                super.onLayout(changed, l, t, r, b);
                if (changed || previousHeight != log.getHeight()) scrollTo(0, log.getHeight());
            }
        };
        history.addView(log);
        panel.addView(history, new LinearLayout.LayoutParams(-1, 0, 1));

        input = new EditText(activity);
        input.setTextColor(WHITE);
        input.setHint("输入消息，最多 60 字");
        input.setHintTextColor(0xffa6cfca);
        input.setSingleLine();
        input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        input.setFilters(new InputFilter[]{(src, a, b, dst, from, to) -> {
            int left = 60 - Character.codePointCount(dst, 0, from) - Character.codePointCount(dst, to, dst.length());
            if (Character.codePointCount(src, a, b) <= left) return null;
            if (left <= 0) return "";
            return src.subSequence(a, Character.offsetByCodePoints(src, a, left));
        }});
        Consumer<String> submit = text -> {
            String msg = text.replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]", " ").replaceAll("^\\p{Z}+|\\p{Z}+$", "");
            if (msg.isEmpty()) return;
            send.accept(msg);
            input.setText("");
            dialog.dismiss();
        };
        LinearLayout quick = new LinearLayout(activity);
        for (String s : QUICK) {
            quick.addView(button(s, false, () -> submit.accept(s)), new LinearLayout.LayoutParams(0, -1, 1));
        }
        panel.addView(quick, -1, dp(46));
        LinearLayout entry = new LinearLayout(activity);
        compactBack = button("返回牌桌", false, dialog::dismiss);
        compactBack.setVisibility(View.GONE);
        compactBack.setSingleLine();
        compactBack.setPadding(0, 0, 0, 0);
        entry.addView(compactBack, dp(146), -1);
        Runnable post = () -> submit.accept(input.getText().toString());
        input.setOnEditorActionListener((v, id, event) -> {
            if (id != EditorInfo.IME_ACTION_SEND) return false;
            post.run();
            return true;
        });
        entry.addView(input, new LinearLayout.LayoutParams(0, -1, 1));
        entry.addView(button("发送", true, post), dp(94), -1);
        panel.addView(entry, -1, dp(48));
        panel.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            boolean compact = b - t < dp(136);
            quick.setVisibility(b - t < dp(204) ? View.GONE : View.VISIBLE);
            header.setVisibility(compact ? View.GONE : View.VISIBLE);
            compactBack.setVisibility(compact ? View.VISIBLE : View.GONE);
        });
    }

    private Button button(String text, boolean primary, Runnable action) {
        Button b = new Button(dialog.getContext());
        b.setText(text);
        b.setTextColor(primary ? DARK : WHITE);
        b.setBackgroundTintList(ColorStateList.valueOf(primary ? GOLD : 0xff10685d));
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private int dp(int value) {
        return Math.round(value * dialog.getContext().getResources().getDisplayMetrics().density);
    }

    void show() {
        panel.requestFocus();
        dialog.show();
        DisplayMetrics m = dialog.getContext().getResources().getDisplayMetrics();
        dialog.getWindow().setLayout(Math.min(dp(540), m.widthPixels - dp(24)), Math.min(dp(332), m.heightPixels - dp(24)));
    }

    void updateTurn(boolean mine, boolean claim, int seconds) {
        seconds = Math.max(0, Math.min(60, seconds));
        String time = " · " + seconds + " 秒";
        String label = mine ? (claim ? "请选碰杠或过" : "轮到你操作") + time : "本局聊天";
        if (mine && seconds == 0) label = "等待牌桌同步";
        if (label.contentEquals(title.getText())) return;
        boolean urgent = mine && seconds <= 10;
        title.setText(label);
        title.setTextColor(urgent ? WHITE : GOLD);
        title.setBackgroundColor(urgent ? 0xffb82220 : DARK);
        compactBack.setText(mine ? (claim ? "回桌碰杠" : "回桌操作") + time : "返回牌桌");
        compactBack.setTextColor(mine && !urgent ? DARK : WHITE);
        compactBack.setBackgroundTintList(ColorStateList.valueOf(urgent ? 0xffb82220 : mine ? GOLD : 0xff10685d));
    }

    void add(int seat, String text) {
        SpannableString line = new SpannableString("  " + "东南西北".charAt(seat) + "家  " + text);
        ImageSpan face = new ImageSpan(log.getContext(), Avatar.image(seat));
        face.getDrawable().setBounds(0, 0, dp(24), dp(24));
        line.setSpan(face, 0, 1, 0);
        if (log.length() > 0) log.append("\n");
        log.append(line);
    }

    void clear() {
        dialog.dismiss();
        updateTurn(false, false, 0);
        log.setText("");
        input.setText("");
    }
}
