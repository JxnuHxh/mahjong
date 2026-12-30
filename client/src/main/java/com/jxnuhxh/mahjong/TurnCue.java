package com.jxnuhxh.mahjong;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;

final class TurnCue {
    private static final int GOLD = 0xffffce78, DARK = 0xff052b30;
    private static final String[] SIDE = {"", "右家", "对家", "左家"};
    private static final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path arrow = new Path();

    static {
        ink.setTextAlign(Paint.Align.CENTER);
        ink.setTypeface(Typeface.DEFAULT_BOLD);
        arrow.moveTo(-9, -23);
        arrow.lineTo(9, -23);
        arrow.lineTo(9, -1);
        arrow.lineTo(25, -1);
        arrow.lineTo(0, 24);
        arrow.lineTo(-25, -1);
        arrow.lineTo(-9, -1);
        arrow.close();
    }

    private TurnCue() {}

    static void draw(Canvas c, int relative, boolean claim, boolean canWin, int left, String seat,
                     int elapsed, int seconds, String status) {
        boolean mine = relative == 0;
        boolean waiting = relative < 0 || relative > 3 || (claim && !mine);
        String title = waiting ? "等待碰杠响应" : !mine ? SIDE[relative] + " · " + seat + " 出牌"
                : claim ? "轮到你选" : canWin ? "你可自摸" : "轮到你出牌";
        if (seconds <= 0 && status == null) title = "等待牌桌同步";

        ink.setColor(0x55001118);
        c.drawRoundRect(488, 244, 792, 350, 25, 25, ink);
        ink.setColor(mine ? 0xffffedb2 : 0xff429687);
        c.drawRoundRect(488, 239, 792, 347, 25, 25, ink);
        ink.setColor(mine ? GOLD : 0xff06383b);
        c.drawRoundRect(490, 241, 790, 345, 23, 23, ink);

        if (!waiting) {
            float pulse = elapsed > 0 && elapsed < 400 ? (float) Math.sin(elapsed * Math.PI / 400) : 0;
            int save = c.save();
            c.translate(540, 293);
            c.rotate(-90f * relative);
            ink.setColor(mine ? 0x55345644 : 0x55ffce78);
            c.drawCircle(0, 0, 39 + 6 * pulse, ink);
            ink.setColor(DARK);
            c.drawCircle(0, 0, 37, ink);
            c.translate(0, 6 * pulse);
            ink.setColor(GOLD);
            c.drawPath(arrow, ink);
            c.restoreToCount(save);
        }

        float x = waiting ? 640 : 683;
        ink.setColor(mine ? DARK : 0xfffff5df);
        ink.setTextSize(36);
        float width = ink.measureText(title);
        if (width > 190) ink.setTextSize(36 * 190 / width);
        c.drawText(title, x, 272 - (ink.ascent() + ink.descent()) / 2, ink);
        ink.setTextSize(22);
        ink.setColor(mine ? 0xff364637 : 0xffa6dfd3);
        c.drawText("余牌 " + left + " 张", x - 44, 317 - (ink.ascent() + ink.descent()) / 2, ink);

        seconds = Math.max(0, Math.min(60, seconds));
        boolean urgent = status == null && seconds <= 10;
        ink.setColor(urgent ? 0xffb82220 : mine ? DARK : 0xff155b56);
        c.drawRoundRect(x + 13, 297, x + 95, 337, 11, 11, ink);
        ink.setTextSize(urgent ? 30 : 25);
        ink.setColor(urgent ? 0xffffffff : GOLD);
        c.drawText(status == null ? seconds + " 秒" : status, x + 54, 317 - (ink.ascent() + ink.descent()) / 2, ink);
    }
}
