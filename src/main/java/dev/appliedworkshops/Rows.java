package dev.appliedworkshops;
import java.util.stream.IntStream;
import net.minecraft.util.Mth;

/**
 * The rows of the production page. In the smallest window there is one of machines and three of patterns. A larger one shows more of both, and more
 * of the list next to them, but only if there is something to show. The screen draws these rows, and the server sends what is in them.
 */
record Rows(int machines, int patterns) {
    /** What the smallest window has room for: workshops on the left, and on the right four rows, three of which always belong to the patterns. */
    static final int FOLDERS = 9, PAGE = 4, PATTERNS = 3, WIDE = 9;
    /** How many more there can be, and how many there are without any need for them: one row would be full too soon. */
    static final int MOST = 14, SPARE = 2;

    /** Machines get the rows they need. The patterns get the others that they need, and what is left over is again for machines. */
    static Rows of(int extra, int machines, int providers) {
        int all = PAGE + extra, patterns = Mth.clamp(all - shelves(machines), PATTERNS, Math.max(PATTERNS, providers));
        return new Rows(all - patterns, patterns);
    }
    static Rows of(int extra, Workshop w) { return of(extra, w.machines.size(), w.providers); }

    /** Behind the last machine there is always a place to store another one. */
    private static int shelves(int machines) { return machines / WIDE + 1; }

    /** All the rows that one workshop could fill. */
    static int needs(int machines, int providers) { return shelves(machines) + Math.max(PATTERNS, providers); }
    /** How many more rows than in the smallest window it takes to show everything, given what each of the workshops needs. */
    static int wanted(IntStream needs) {
        var all = needs.summaryStatistics();
        return Math.max(SPARE, Math.max((int) all.getCount() - FOLDERS, Math.max(PAGE, all.getMax()) - PAGE)); // Of none at all, the highest is far below zero.
    }
    static int wanted(Room room) { return wanted(room.workshops.stream().mapToInt(w -> needs(w.machines.size(), w.providers))); }

    /** Rooms to recover, which take a bit more each. */
    static int rooms(int extra) { return 3 + extra * 3 / 4; }

    /** That place takes the ninth of a single row that has to be scrolled, or there would be machines nobody ever gets to see. */
    private int wide() { return machines == 1 ? WIDE - 1 : WIDE; }
    /** The first row in view when the list is scrolled to its end. */
    int last(int stored) { return machines == 1 ? Math.max(0, stored - 1) / wide() : Math.max(0, shelves(stored) - machines); }
    int row(int index) { return index / wide(); }
    int start(int row) { return row * wide(); }
    /** Behind the last machine in view, which is where that place is. */
    int end(int row, int stored) { return Math.min(stored, start(row) + machines * WIDE - 1); }
}
