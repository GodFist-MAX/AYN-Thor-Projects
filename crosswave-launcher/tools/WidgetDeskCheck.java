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
    }
}
