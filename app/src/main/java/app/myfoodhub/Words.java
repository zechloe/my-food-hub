package app.myfoodhub;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/** The words of one recording, a line at a time, with the moment each word was said. */
final class Words {
    /** A silence at least this long is shown with its length. */
    static final double QUIET = 8;

    static final class Line {
        double t, e;
        String x;      // the words, or null for a pause that was pressed
        double[] w;    // when each word starts
        boolean fresh; // said since the last time Record or Resume was pressed

        Line(double t, double e, String x, double[] w) {
            this.t = t;
            this.e = e;
            this.x = x;
            this.w = w;
        }
    }

    private final List<Line> lines = new ArrayList<>();
    private int version;

    synchronized int version() {
        return version;
    }

    synchronized void add(double t, double e, String x, double[] w) {
        Line l = new Line(t, Math.max(e, t + .1), x, w);
        l.fresh = true;
        lines.add(l);
        sort();
    }

    synchronized void pause(double t) {
        lines.add(new Line(t, t, null, null));
        sort();
    }

    private void sort() {
        Collections.sort(lines, (a, b) -> Double.compare(a.t, b.t));
        version++;
    }

    /** Record or Resume was pressed. */
    synchronized void settle() {
        for (Line l : lines) l.fresh = false;
    }

    /** Recording over starts at p, so a line that runs past p stops there. */
    synchronized void cutAt(double p) {
        for (Iterator<Line> i = lines.iterator(); i.hasNext(); ) {
            Line l = i.next();
            if (l.x == null || l.t >= p || l.e <= p) continue;
            int n = 0;
            while (n < l.w.length && l.w[n] < p) n++;
            if (n == 0) {
                i.remove();
            } else if (n < l.w.length) {
                l.x = join(l.x.split(" "), 0, n) + "…";
                l.w = java.util.Arrays.copyOf(l.w, n);
            }
            l.e = Math.min(l.e, p);
        }
        version++;
    }

    /** What was said between a and b has been recorded over. */
    synchronized void replace(double a, double b) {
        boolean changed = false;
        for (Iterator<Line> i = lines.iterator(); i.hasNext(); ) {
            Line l = i.next();
            if (l.fresh || l.t < a - .001 || l.t >= b) continue;
            changed = true;
            if (l.x == null || l.e <= b) {
                i.remove();
                continue;
            }
            int n = 0;
            while (n < l.w.length && l.w[n] < b) n++;
            if (n == l.w.length) {
                i.remove();
            } else if (n > 0) {
                l.x = "…" + join(l.x.split(" "), n, l.w.length);
                l.w = java.util.Arrays.copyOfRange(l.w, n, l.w.length);
                l.t = l.w[0];
            } else {
                changed = false;
            }
        }
        if (changed) sort();
    }

    /** Keeps only the pauses that were pressed, so the whole recording can be written again. */
    synchronized void clearWords() {
        lines.removeIf(l -> l.x != null);
        version++;
    }

    synchronized void dropEndPauses() {
        while (!lines.isEmpty() && lines.get(lines.size() - 1).x == null) lines.remove(lines.size() - 1);
        version++;
    }

    private static String join(String[] a, int from, int to) {
        StringBuilder s = new StringBuilder();
        for (int i = from; i < Math.min(to, a.length); i++) s.append(i > from ? " " : "").append(a[i]);
        return s.toString();
    }

    private static String n(double v) {
        return String.format(Locale.US, "%.2f", v);
    }

    /** The lines as the page keeps them. Long silences become lines of their own. */
    synchronized String json(double dur) {
        StringBuilder s = new StringBuilder("[");
        double end = 0;
        for (Line l : lines) {
            quiet(s, end, l.t);
            comma(s);
            s.append("{\"t\":").append(n(l.t));
            if (l.x == null) {
                s.append(",\"pause\":1}");
                end = Math.max(end, l.t);
                continue;
            }
            s.append(",\"e\":").append(n(l.e)).append(",\"x\":").append(quote(l.x)).append(",\"w\":[");
            for (int i = 0; i < l.w.length; i++) s.append(i > 0 ? "," : "").append(n(l.w[i] - l.t));
            s.append("]}");
            end = Math.max(end, l.e);
        }
        if (dur > 0) quiet(s, end, dur);
        return s.append("]").toString();
    }

    private void quiet(StringBuilder s, double a, double b) {
        if (b - a < QUIET) return;
        comma(s);
        s.append("{\"t\":").append(n(a)).append(",\"gap\":").append(n(b - a)).append("}");
    }

    private static void comma(StringBuilder s) {
        if (s.length() > 1) s.append(",");
    }

    static String quote(String x) {
        StringBuilder s = new StringBuilder("\"");
        for (char c : x.toCharArray()) {
            if (c == '"' || c == '\\') s.append('\\').append(c);
            else if (c < 32 || c == 0x2028 || c == 0x2029) s.append(String.format("\\u%04x", (int) c));
            else s.append(c);
        }
        return s.append("\"").toString();
    }

    /** Turns the speech model's pieces into words with times. A piece that starts with a space starts a word. */
    static Line fromPieces(String text, String[] piece, float[] at, double from, double end) {
        text = text.trim().replaceAll("\\s+", " ");
        boolean letters = false;
        for (char c : text.toCharArray()) letters |= Character.isLetterOrDigit(c);
        if (!letters) return null;
        String[] words = text.split(" ");
        List<Double> t = new ArrayList<>();
        for (int i = 0; i < piece.length && i < at.length; i++) {
            char c = piece[i].isEmpty() ? 'x' : piece[i].charAt(0);
            if (i == 0 || c == ' ' || c == '\u2581') t.add(from + at[i]);
        }
        double[] w = new double[words.length];
        double a = t.isEmpty() ? from : t.get(0);
        for (int i = 0; i < w.length; i++) w[i] = t.size() == w.length ? t.get(i) : a + (end - a) * i / w.length;
        return new Line(w[0], Math.max(end, w[w.length - 1] + .2), String.join(" ", words), w);
    }
}
