package app.myfoodhub;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import org.json.JSONArray;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recipes on white letter-size pages, each one starting on a new page. */
final class Pdf {
    private static final int W = 612, H = 792, SIDE = 70, TOP = 78, END = 730;
    private static final Pattern START = Pattern.compile("^(•|\\d+\\.|\\d+:\\d\\d(?::\\d\\d)?)\\s+");

    private final PdfDocument d = new PdfDocument();
    private PdfDocument.Page page;
    private Canvas c;
    private int pages;
    private float y;

    private Pdf() {
    }

    private void next() {
        if (page != null) d.finishPage(page);
        page = d.startPage(new PdfDocument.PageInfo.Builder(W, H, ++pages).create());
        c = page.getCanvas();
        y = TOP;
    }

    /** Each recipe is a list of [kind, words], where kind is t for its title, h for a heading and p for the rest. */
    static void write(File f, JSONArray recipes) throws IOException {
        Pdf p = new Pdf();
        try {
            for (int i = 0; i < recipes.length(); i++) {
                p.next();
                JSONArray blocks = recipes.optJSONArray(i);
                for (int k = 0; blocks != null && k < blocks.length(); k++) {
                    JSONArray b = blocks.optJSONArray(k);
                    p.block(b.optString(0), b.optString(1));
                }
            }
            if (p.page == null) p.next();
            p.d.finishPage(p.page);
            try (FileOutputStream o = new FileOutputStream(f)) {
                p.d.writeTo(o);
            }
        } finally {
            p.d.close();
        }
    }

    private void block(String kind, String text) {
        boolean title = "t".equals(kind), head = "h".equals(kind);
        TextPaint t = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(0xFF1A1A1A);
        t.setTextSize(title ? 26 : head ? 15.5f : 11.5f);
        t.setTypeface(title || head ? Typeface.create(Typeface.DEFAULT, Typeface.BOLD) : Typeface.DEFAULT);
        float line = t.getTextSize() * (title ? 1.25f : 1.5f), in = 0;
        if (head) {
            y += 12;
            if (y + line * 2.4f > END) next(); // a heading never sits alone at the bottom
        }
        String mark = null;
        Matcher m = START.matcher(text);
        if (!title && !head && m.find()) {
            mark = m.group(1);
            text = text.substring(m.end());
            in = mark.contains(":") ? 46 : mark.equals("•") ? 14 : 22;
        }
        StaticLayout l = StaticLayout.Builder.obtain(text, 0, text.length(), t, (int) (W - SIDE * 2 - in))
                .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).build();
        for (int i = 0; i < l.getLineCount(); i++) {
            if (y + line > END + 12) next();
            if (i == 0 && mark != null) c.drawText(mark, SIDE, y, t);
            c.drawText(text.substring(l.getLineStart(i), l.getLineEnd(i)).trim(), SIDE + in, y, t);
            y += line;
        }
        y += title ? 2 : head ? 1 : 2.5f;
    }
}
