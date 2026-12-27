package app.cardash.home;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Refuels, and what follows from them: fuel left, range, mileage and cost. Plain Java, so it can be tested on a computer. */
final class Fuel {
    static final class Fill {
        final long time;
        final double litres, cost, km, left;
        final boolean full;
        /** km: distance this display had counted by then. left: litres in the tank after it. */
        Fill(long time, double litres, double cost, double km, boolean full, double left) { this.time = time; this.litres = litres; this.cost = cost; this.km = km; this.full = full; this.left = left; }
    }

    final List<Fill> fills = new ArrayList<>();
    double tank = 40, usual = 15;

    static Fuel parse(String s) {
        Fuel f = new Fuel();
        for (String line : s.split("\n")) {
            String[] p = line.split(" ");
            try {
                if (p.length == 2) { f.tank = Double.parseDouble(p[0]); f.usual = Double.parseDouble(p[1]); }
                else if (p.length == 6) f.fills.add(new Fill(Long.parseLong(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]), p[4].equals("1"), Double.parseDouble(p[5])));
            } catch (NumberFormatException e) { /* Keep what is readable. */ }
        }
        return f;
    }

    String save() {
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "%.1f %.2f", tank, usual));
        for (Fill f : fills) b.append(String.format(Locale.ROOT, "\n%d %.3f %.2f %.3f %d %.3f", f.time, f.litres, f.cost, f.km, f.full ? 1 : 0, f.left));
        return b.toString();
    }

    void add(long time, double litres, double cost, double km, boolean full) {
        double before = fills.isEmpty() ? tank * .1 : left(km);
        fills.add(new Fill(time, litres, cost, km, full, full ? tank : Math.min(tank, before + litres)));
        while (fills.size() > 200) fills.remove(0);
    }

    void undo() { if (!fills.isEmpty()) fills.remove(fills.size() - 1); }

    Fill last() { return fills.isEmpty() ? null : fills.get(fills.size() - 1); }

    /** True once two full tanks give a real figure. */
    boolean measured() { return real() > 0; }

    double kmpl() { double r = real(); return r > 0 ? r : usual; }

    /** Distance from the first full tank to the last one, over the fuel that went in between. */
    private double real() {
        int a = -1, b = -1;
        for (int i = 0; i < fills.size(); i++) if (fills.get(i).full) { if (a < 0) a = i; b = i; }
        if (a < 0 || a == b) return 0;
        double litres = 0, km = fills.get(b).km - fills.get(a).km;
        for (int i = a + 1; i <= b; i++) litres += fills.get(i).litres;
        double r = litres > 0 ? km / litres : 0;
        return km >= 50 && r > 2 && r < 80 ? r : 0; // Else GPS missed part of the way.
    }

    /** Litres now, or -1 before the first refuel. */
    double left(double km) { Fill f = last(); return f == null ? -1 : Math.max(0, f.left - Math.max(0, km - f.km) / kmpl()); }

    double range(double km) { double l = left(km); return l < 0 ? -1 : l * kmpl(); }

    double spentSince(long time) { double s = 0; for (Fill f : fills) if (f.time >= time) s += f.cost; return s; }
}
