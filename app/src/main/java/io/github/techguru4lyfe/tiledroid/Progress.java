package io.github.techguru4lyfe.tiledroid;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns the engine's once-a-second report into a timeline: what started when, what runs now and what has taken
 * longest. Time only counts while the phone runs, so a pause does not make a step look slow. No Android classes here.
 */
final class Progress {
    /** Words shown to the user, in this order. */
    static final int RUNNING = 0, STAGE = 1, CPU = 2, DISK = 3, NOW = 4, LONGEST = 5, SCREEN = 6, RESTART = 7, BIOS = 8, LOADER = 9, WINDOWS = 10, UNKNOWN = 11, WORDS = 12;
    private static final int KEEP = 400;

    private final String[] w;
    private final Map<String, Long> busy = new LinkedHashMap<>();
    private final List<String> events = new ArrayList<>();
    private final List<String> now = new ArrayList<>();
    private long running, stageSince, screenAt, reportAt, read = -1, written, readRate, writeRate;
    private int stage = -1, resets = -1;
    private String cpu = "";

    Progress(String[] words) { w = words; }

    static String time(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    synchronized void pass(long ms) { running += ms; }

    private void event(String s) {
        events.add(time(running) + "  " + s);
        if (events.size() > KEEP) events.remove(0);
    }

    private void stage(int s) {
        // interrupts and the BIOS switch modes all the time; only moving on counts
        if (s <= stage) return;
        stage = s;
        stageSince = running;
        event(w[BIOS + s]);
    }

    /** One report of the engine; see report() in ui/app-screen.c. */
    synchronized void report(String text) {
        long span = Math.max(1, running - reportAt);
        reportAt = running;
        now.clear();
        for (String line : text.split("\n")) {
            String[] p = line.split(" ", 3);
            try {
                switch (p[0]) {
                    case "stage": stage(p[1].equals("kernel") ? 2 : p[1].equals("loader") ? 1 : 0); break;
                    case "resets": {
                        int n = Integer.parseInt(p[1]);
                        if (resets >= 0 && n > resets) { event(w[RESTART]); stage = -1; }
                        resets = n;
                        break;
                    }
                    // a blinking text cursor is not news
                    case "drawn": if (Long.parseLong(p[1]) > 150) screenAt = running; break;
                    case "cpu": cpu = line.substring(4).trim().replace(" ", "% ") + "%"; break;
                    case "disk": {
                        long r = Long.parseLong(p[1]), o = Long.parseLong(p[2]);
                        if (read >= 0 && r >= read) { readRate = (r - read) * 1000 / span; writeRate = (o - written) * 1000 / span; }
                        read = r;
                        written = o;
                        break;
                    }
                    case "run": {
                        int share = Integer.parseInt(p[1]);
                        Long had = busy.get(p[2]);
                        if (had == null) event(p[2]);
                        busy.put(p[2], (had == null ? 0 : had) + span * share / 100);
                        now.add(p[2] + " " + share + "%");
                        break;
                    }
                }
            } catch (NumberFormatException | IndexOutOfBoundsException ignored) { }   // a line this version does not know
        }
    }

    private static String rate(long b) { return String.format(Locale.ROOT, "%.1f MB/s", b / 1048576.0); }

    private String longest(int n) {
        List<Map.Entry<String, Long>> l = new ArrayList<>(busy.entrySet());
        l.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < Math.min(n, l.size()); i++) s.append(i == 0 ? "" : ", ").append(l.get(i).getKey()).append(' ').append(time(l.get(i).getValue()));
        return s.toString();
    }

    private String head(int programs) {
        String n = now.isEmpty() ? w[UNKNOWN] : String.join(", ", now.subList(0, Math.min(programs, now.size())));
        return w[RUNNING] + " " + time(running) + "\n"
                + w[STAGE] + " " + (stage < 0 ? "-" : w[BIOS + stage] + " " + time(running - stageSince)) + "\n"
                + w[SCREEN] + " " + time(running - screenAt) + "\n"
                + w[CPU] + " " + cpu + "\n"
                + w[DISK] + " " + rate(readRate) + " / " + rate(writeRate) + "\n"
                + w[NOW] + " " + n + "\n"
                + (busy.isEmpty() ? "" : w[LONGEST] + " " + longest(programs) + "\n");
    }

    /** The panel: the state, then the newest events, newest last. */
    synchronized String panel(int lines) {
        int n = Math.max(0, Math.min(events.size(), lines));
        return head(3) + "\n" + String.join("\n", events.subList(events.size() - n, events.size()));
    }

    /** Everything, for the clipboard. */
    synchronized String all() { return head(20) + "\n" + String.join("\n", events) + "\n"; }

    synchronized String store() {
        StringBuilder s = new StringBuilder("time " + running + " " + stage + " " + stageSince + " " + screenAt + "\n");
        for (Map.Entry<String, Long> e : busy.entrySet()) s.append("busy ").append(e.getValue()).append(' ').append(e.getKey()).append('\n');
        for (String e : events) s.append("event ").append(e).append('\n');
        return s.toString();
    }

    synchronized void restore(String text) {
        for (String line : text.split("\n")) try {
            String[] p = line.split(" ", 3);
            if (p[0].equals("busy")) busy.put(p[2], Long.parseLong(p[1]));
            else if (p[0].equals("event")) events.add(line.substring(6));
            else if (p[0].equals("time")) {
                String[] t = line.split(" ");
                running = reportAt = Long.parseLong(t[1]);
                stage = Integer.parseInt(t[2]);
                stageSince = Long.parseLong(t[3]);
                screenAt = Long.parseLong(t[4]);
            }
        } catch (NumberFormatException | IndexOutOfBoundsException ignored) { }
    }
}
