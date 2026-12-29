package com.jxnuhxh.mahjong;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Consumer;

final class RoomCode {
    private static final int GOLD = 0xffffce78, JADE = 0xff10685d, BLUE = 0xff124458;
    private final float density;

    static void show(Activity host, Consumer<String> enter) {
        new RoomCode(host, enter);
    }

    private RoomCode(Activity host, Consumer<String> enter) {
        DisplayMetrics m = host.getResources().getDisplayMetrics();
        density = m.density;
        Dialog dialog = new Dialog(host, android.R.style.Theme_Material_Dialog_NoActionBar);
        dialog.setCanceledOnTouchOutside(false);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xff071e38, 0xff06483f});
        bg.setCornerRadius(dp(22));
        bg.setStroke(dp(1), 0xff276265);
        dialog.getWindow().setBackgroundDrawable(bg);
        LinearLayout root = new LinearLayout(host);
        root.setPadding(dp(12), dp(12), dp(12), dp(12));
        root.setMotionEventSplittingEnabled(false);
        LinearLayout form = group(root);
        form.setPadding(0, 0, dp(12), 0);
        LinearLayout pad = group(root);
        StringBuilder code = new StringBuilder(6);
        cell(group(form), "输入六位房号", 21, 0, null);
        LinearLayout digits = group(form);
        TextView[] slots = new TextView[6];
        for (int i = 0; i < 6; i++) slots[i] = cell(digits, "", 28, 0xff04182b, null);
        LinearLayout actions = group(form);
        cell(actions, "返回", 17, JADE, dialog::dismiss);
        TextView join = cell(actions, "加入", 19, GOLD, () -> {
            if (code.length() != 6 || !dialog.isShowing()) return;
            dialog.dismiss();
            enter.accept(code.toString());
        });
        Runnable refresh = () -> {
            for (int i = 0; i < 6; i++) slots[i].setText(i < code.length() ? code.substring(i, i + 1) : "");
            join.setEnabled(code.length() == 6);
            join.setAlpha(join.isEnabled() ? 1f : .4f);
        };
        refresh.run();
        String[][] keys = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"粘贴", "0", "删除"}};
        for (String[] row : keys) {
            LinearLayout line = group(pad);
            for (String key : row) {
                boolean digit = key.length() == 1;
                cell(line, key, digit ? 25 : 16, digit ? BLUE : JADE, () -> {
                    if (key.equals("粘贴")) {
                        ClipData clip = host.getSystemService(ClipboardManager.class).getPrimaryClip();
                        CharSequence s = clip != null && clip.getItemCount() == 1 ? clip.getItemAt(0).getText() : null;
                        if (s == null || s.length() != 6 || !s.toString().matches("[0-9]{6}")) {
                            Toast.makeText(host, "请先复制六位数字房号", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        code.replace(0, code.length(), s.toString());
                    } else if (key.equals("删除")) {
                        if (code.length() > 0) code.deleteCharAt(code.length() - 1);
                    } else if (code.length() < 6) code.append(key);
                    refresh.run();
                });
            }
        }
        dialog.setContentView(root);
        dialog.show();
        dialog.getWindow().setLayout(Math.min(dp(660), m.widthPixels - dp(88)), Math.min(dp(316), m.heightPixels - dp(32)));
    }

    private int dp(int n) { return Math.round(n * density); }

    private LinearLayout group(LinearLayout parent) {
        LinearLayout child = new LinearLayout(parent.getContext());
        boolean row = parent.getOrientation() == LinearLayout.HORIZONTAL;
        child.setOrientation(row ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        parent.addView(child, new LinearLayout.LayoutParams(row ? 0 : -1, row ? -1 : 0, 1));
        return child;
    }

    private TextView cell(LinearLayout row, String text, int size, int color, Runnable click) {
        TextView v = click == null ? new TextView(row.getContext()) : new Button(row.getContext());
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(10));
        v.setBackground(click == null ? shape : new RippleDrawable(ColorStateList.valueOf(0x40ffffff), shape, null));
        if (click != null) v.setOnClickListener(view -> click.run());
        v.setPadding(0, 0, 0, 0);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(color == GOLD ? 0xff052b30 : color == 0 ? GOLD : 0xfffff5df);
        v.setText(text);
        v.setMaxLines(1);
        v.setAutoSizeTextTypeUniformWithConfiguration(12, size, 1, TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        row.addView(v, lp);
        return v;
    }
}
