package dev.thorfiles.cloud;

import android.graphics.Rect;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Screen;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Password;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.List;

/**
 * One service: on one display what the app needs from it and who is signed in, on the other the steps that lead there.
 * The values are kept as soon as they are typed.
 */
final class ServiceScreen extends Screen {
    private static final int WIDE = 720;
    private static final long SOON = 600;
    /** The last one that was opened, until it closes. */
    private static ServiceScreen last;

    private final Service service;
    /** What is in the fields, what is stored, and what was built into the app. All null until they are read. */
    private String[] typed, stored, built;
    private final Runnable keep = () -> keep(() -> { }), news = () -> Work.main(this::accounts);

    private Field[] fields;
    private TextView[] odd;
    private LinearLayout accounts;
    private Btn signIn;
    private boolean two;
    /** The step whose page was opened last, and where it is now. The app shows it again when the browser covers the other display. */
    private int at = -1;
    private View step, page;

    private ServiceScreen(Service service) {
        this.service = service;
        int n = service.values.size();
        Work.run(stop -> {
            String[] t = new String[n], b = new String[n];
            for (int i = 0; i < n; i++) {
                t[i] = Cloud.ACCOUNTS.typed(service.values.get(i));
                b[i] = Cloud.ACCOUNTS.built(service.values.get(i));
            }
            return new String[][] {t, b};
        }, all -> {
            typed = all[0];
            stored = typed.clone();
            built = all[1];
            again();
        }, Say::failed);
    }

    /** Opens the screen of this service, if it isn't the one in front already. */
    static void show(Service s) {
        if (last != null && last.service == s && last.isFront()) return;
        last = new ServiceScreen(s);
        Deck.open(last);
    }

    @Override
    protected String title() {
        return service.name;
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top);
        View mine = values(k), steps = steps(k);
        two = bottom != null;
        top.setBackgroundColor(k.look.ground);
        if (bottom != null) {
            bottom.setBackgroundColor(k.look.ground);
            Kit.fill(top, k.column(bar(k, service.name), k.growDown(k.scroll(mine))));
            Kit.fill(bottom, k.column(bar(k, "Steps at " + service.name), k.growDown(k.scroll(steps))));
        } else if (top.getResources().getConfiguration().screenWidthDp < WIDE) {
            View all = k.column(mine, k.rule(), k.pad(k.column(k.head("Steps at " + service.name)), 8, 0), steps), to = step;
            ScrollView scroll = k.scroll(all);
            Kit.fill(top, k.column(bar(k, service.name), k.growDown(scroll)));
            if (to != null) scroll.post(() -> {
                Rect r = new Rect(0, 0, 1, 1);
                scroll.offsetDescendantRectToMyCoords(to, r);
                scroll.scrollTo(0, r.top);
            });
        } else {
            View line = new View(k.context);
            line.setBackgroundColor(k.look.line);
            LinearLayout l = new LinearLayout(k.context);
            l.addView(k.column(bar(k, service.name), k.growDown(k.scroll(mine))), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            l.addView(line, new LinearLayout.LayoutParams(Math.max(1, k.dp(1)), ViewGroup.LayoutParams.MATCH_PARENT));
            l.addView(k.column(bar(k, "Steps at " + service.name), k.growDown(k.scroll(steps))), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            Kit.fill(top, l);
        }
        Cloud.ACCOUNTS.watch(news);
        accounts();
    }

    private static View bar(Kit k, String title) {
        LinearLayout l = k.line(k.grow(k.text(Type.TITLE, title)));
        l.setBackgroundColor(k.look.bar);
        l.setMinimumHeight(k.dp(54));
        return k.pad(l, 18, 5);
    }

    private View values(Kit k) {
        LinearLayout l = k.pad(k.column(), 8, 8);
        l.addView(k.pad(k.text(Type.BODY, service.name + " only lets in apps that somebody has registered there. Follow the steps once, and put in what you get."), 14, 8));
        int n = typed == null ? 0 : typed.length;
        fields = new Field[n];
        odd = new TextView[n];
        for (int i = 0; i < n; i++) field(k, l, i);
        signIn = k.mainButton(Icons.KEY, "Sign in", this::signIn);
        signIn.enabled(typed != null);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.setMargins(k.dp(14), k.dp(12), 0, k.dp(8));
        l.addView(signIn, p);
        accounts = k.column();
        l.addView(accounts);
        return l;
    }

    private void field(Kit k, LinearLayout l, int i) {
        Service.Value v = service.values.get(i);
        Field f = v.secret ? k.password(v.label) : k.field(v.label, "").mono();
        f.set(typed[i]);
        if (!built[i].isEmpty()) f.hint("Built into this app");
        TextView note = k.pad(k.text(Type.NOTE, ""), 4, 4);
        f.onChange(s -> {
            typed[i] = text(i);
            Work.never(keep);
            Work.later(SOON, keep);
            look(i);
        });
        fields[i] = f;
        odd[i] = note;
        l.addView(k.pad(k.column(f, note), 14, 4));
        look(i);
    }

    private String text(int i) {
        return fields[i] instanceof Password ? new String(((Password) fields[i]).chars()).trim() : fields[i].text().trim();
    }

    /** What the line below a field says. */
    private void look(int i) {
        Service.Value v = service.values.get(i);
        String wrong = v.odd(typed[i]);
        Kit k = Kit.of(odd[i]);
        odd[i].setTextColor(wrong != null ? k.look.warn : k.look.dim);
        odd[i].setText(wrong != null ? "That looks like something else. " + wrong : built[i].isEmpty() ? ""
                : typed[i].isEmpty() ? (v.secret ? "" : built[i] + "\n") + "What you type here comes first." : "This comes before the one that was built into this app.");
        odd[i].setVisibility(odd[i].length() == 0 ? View.GONE : View.VISIBLE);
    }

    /** Stores what has changed. The last text wins, also if two of these overlap. */
    private void keep(Runnable then) {
        Work.never(keep);
        if (typed == null) return;
        Work.run(stop -> {
            store();
            return null;
        }, x -> then.run(), Say::failed);
    }

    private synchronized void store() throws IOException {
        for (int i = 0; i < typed.length; i++) {
            String now = typed[i];
            if (now.equals(stored[i])) continue;
            Cloud.ACCOUNTS.value(service.values.get(i), now);
            stored[i] = now;
        }
    }

    private void signIn() {
        if (typed == null) return;
        for (int i = 0; i < typed.length; i++) {
            if (!service.values.get(i).needed || !typed[i].isEmpty() || !built[i].isEmpty()) continue;
            fields[i].error("That comes first. The steps say where you get it.");
            return;
        }
        keep(() -> SignInScreen.begin(service, null, null));
    }

    private void accounts() {
        if (accounts == null) return;
        Kit k = Kit.of(accounts);
        List<Account> all = Cloud.at(service);
        signIn.label(all.isEmpty() ? "Sign in" : "Add another account");
        accounts.removeAllViews();
        if (all.isEmpty()) return;
        accounts.addView(k.head("Accounts"));
        for (Account a : all) accounts.addView(CloudPage.line(k.row(Icons.CLOUD, a.name, null), k.look.warn, a));
    }

    private View steps(Kit k) {
        LinearLayout l = k.pad(k.column(), 8, 8);
        List<Step> steps = service.steps();
        step = null;
        page = null;
        for (int i = 0; i < steps.size(); i++) {
            TextView number = k.text(Type.BODY, i + 1 + ".", k.accent);
            number.setMinWidth(k.dp(26));
            LinearLayout text = k.pad(k.line(number, k.grow(k.text(Type.BODY, steps.get(i).text))), 14, 8);
            text.setGravity(Gravity.TOP);
            l.addView(text);
            for (Step.Part p : steps.get(i).parts) {
                View v = part(k, p, i);
                l.addView(v, indented(k));
                if (i != at || p.is != Step.Is.PAGE) continue;
                step = text;
                page = v;
            }
        }
        return l;
    }

    private static LinearLayout.LayoutParams indented(Kit k) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.leftMargin = k.dp(26);
        return p;
    }

    private View part(Kit k, Step.Part p, int step) {
        switch (p.is) {
            case PAGE:
                return k.row(Icons.OPEN_WITH, p.label, p.value.replaceFirst("https://", "")).run(() -> {
                    at = step;
                    Browser.beside(p.value);
                });
            case COPY:
                String value = p.value.equals(Step.FINGERPRINT) ? Cloud.fingerprint() : p.value;
                Row r = k.row(null, value, p.label).endIcon(Icons.COPY);
                r.setContentDescription("Copy " + (value.length() > 40 ? p.label : value));
                return r.run(() -> {
                    Cloud.copy(p.label, value);
                    r.endIcon(Icons.CHECK);
                    Work.later(1500, () -> r.endIcon(Icons.COPY));
                });
            case TICK:
                return k.row(Icons.CHECK, p.value, p.label);
            default:
                throw new AssertionError(p.is);
        }
    }

    @Override
    protected void detach() {
        Cloud.ACCOUNTS.unwatch(news);
        accounts = null;
    }

    @Override
    protected void closed() {
        if (last == this) last = null;
        keep(() -> { });
    }

    @Override
    protected View first(boolean second) {
        if (page != null && second == two) return page;
        if (second || fields == null || fields.length == 0) return null;
        return typed[0].isEmpty() && built[0].isEmpty() ? fields[0] : signIn;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        return two ? Hints.of("B", "Back", Press.of(Press.Key.R2), "Other screen") : Hints.of("B", "Back");
    }
}
