package dev.crosswave.launcher;

/** Runs the widget panel's add, remove, save and listen steps with no Android device. */
public class WidgetDeskCheck {
    public static void main(String[] args) {
        WidgetDesk d = new WidgetDesk();
        System.out.println("listening " + d.listening);
        d.startListening();
        System.out.println("start " + d.listening);
        int id = d.allocate();
        WidgetDesk.Slot w = d.bind(id, "com.example/.Clock", 2, 2);
        System.out.println("bind " + w.appWidgetId + " " + w.provider + " " + w.cellX + "," + w.cellY + " " + w.spanX + "x" + w.spanY);
        WidgetDesk.Slot t = d.pin("com.example.music", "play", "Play");
        System.out.println("pin " + t.appWidgetId + " " + t.pkg + " " + t.shortcut + " " + t.label + " " + t.cellX + "," + t.cellY);
        boolean moved = d.move(w.appWidgetId, 0, 1);
        System.out.println("move " + moved + " " + d.find(w.appWidgetId).cellX + "," + d.find(w.appWidgetId).cellY);
        boolean sized = d.resize(w.appWidgetId, 2, 1);
        System.out.println("resize " + sized + " " + d.find(w.appWidgetId).spanX + "x" + d.find(w.appWidgetId).spanY);
        String saved = d.persist();
        System.out.println("persist " + saved.replace('\n', '|'));
        boolean removed = d.remove(w.appWidgetId);
        System.out.println("remove " + removed + " " + d.slots.size());
        d.stopListening();
        System.out.println("stop " + d.listening);
        WidgetDesk again = new WidgetDesk();
        again.restore(saved);
        again.startListening();
        WidgetDesk.Slot a = again.slots.get(0);
        WidgetDesk.Slot b = again.slots.get(1);
        System.out.println("restore " + again.listening + " " + again.slots.size() + " " + a.provider + " " + a.cellX + "," + a.cellY
                + " " + a.spanX + "x" + a.spanY + " " + b.label + " " + b.pkg);
        again.stopListening();
        System.out.println("cycle " + again.listening);

        // Two open menus share one host. Only the one that started last stops it, also when that is the older menu.
        WidgetDesk older = new WidgetDesk();
        WidgetDesk newer = new WidgetDesk();
        older.startListening();
        newer.startListening();
        System.out.print("shared " + older.stopListening() + " " + newer.stopListening());
        newer.startListening();
        older.startListening();
        System.out.println(" back " + newer.stopListening() + " " + older.stopListening());

        // The open side is 1056 of 1920 pixels in standard. Buttons that need more of it leave room for fewer columns.
        System.out.println("columns " + WidgetDesk.columns(1000, 214) + " " + WidgetDesk.columns(1000, 280) + " " + WidgetDesk.columns(400, 280)
                + " " + WidgetDesk.columns(100, 280));

        // Pins fill whole visible rows, and stop when there are no more.
        WidgetDesk full = new WidgetDesk();
        full.fit(4, 4);
        int pinned = 0;
        while (full.pin("com.example.app" + pinned, "", "App " + pinned) != null && pinned < 100) pinned++;
        System.out.println("full " + pinned + " room " + full.room() + " apart " + apart(full.arrange(4, 4)));
        System.out.println("full bind " + full.bind(7, "com.example/.Clock", 2, 2));

        // Beside an open list there are fewer columns: cells that are still there stay, the others move into gaps.
        WidgetDesk side = new WidgetDesk();
        side.restore(line("tile", -1, "Left", 0, 0, 1, 1) + line("tile", -2, "Right", 3, 0, 1, 1) + line("widget", 5, "", 1, 1, 2, 2)
                + line("tile", -3, "Under", 0, 5, 1, 1));
        side.fit(4, 4);
        String home = side.persist();
        System.out.println("strip " + text(side.arrange(2, 4)) + " apart " + apart(side.arrange(2, 4)) + " saved " + home.equals(side.persist()));
        System.out.println("whole " + text(side.arrange(4, 4)) + " apart " + apart(side.arrange(4, 4)));

        // Two slots saved in one cell come apart, and an edit saves what is on screen.
        WidgetDesk stacked = new WidgetDesk();
        stacked.restore(line("tile", -1, "One", 0, 0, 1, 1) + line("tile", -2, "Two", 0, 0, 1, 1));
        stacked.fit(3, 3);
        System.out.println("stacked " + text(stacked.arrange(3, 3)) + " onto " + stacked.move(-2, 0, 0) + " beside " + stacked.move(-2, 2, 1)
                + " off " + stacked.move(-2, 3, 0) + " saved " + text(stacked.arrange(3, 3)));

        // A grid with one cell left takes a widget in the size that fits.
        WidgetDesk tight = new WidgetDesk();
        tight.fit(2, 2);
        for (int i = 0; i < 3; i++) tight.pin("com.example.app" + i, "", "App " + i);
        WidgetDesk.Slot small = tight.bind(9, "com.example/.Clock", 2, 2);
        System.out.println("tight " + small.cellX + "," + small.cellY + " " + small.spanX + "x" + small.spanY + " room " + tight.room());
    }

    private static String line(String kind, int id, String label, int x, int y, int w, int h) {
        return kind + "\t" + id + "\t\tcom.example\t\t" + label + "\t" + x + "\t" + y + "\t" + w + "\t" + h + "\n";
    }

    private static String text(int[][] at) {
        StringBuilder sb = new StringBuilder();
        for (int[] c : at) sb.append(sb.length() == 0 ? "" : " ").append(c == null ? "none" : c[0] + "," + c[1] + ":" + c[2] + "x" + c[3]);
        return sb.toString();
    }

    private static boolean apart(int[][] at) {
        for (int i = 0; i < at.length; i++) {
            for (int j = i + 1; j < at.length; j++) {
                int[] a = at[i], b = at[j];
                if (a != null && b != null && a[0] < b[0] + b[2] && b[0] < a[0] + a[2] && a[1] < b[1] + b[3] && b[1] < a[1] + a[3]) return false;
            }
        }
        return true;
    }
}
