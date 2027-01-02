package dev.thorfiles.nav;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public class OrderTest {
    private static String names(Order o, FileItem... items) {
        List<FileItem> all = new ArrayList<>(Arrays.asList(items));
        Collections.shuffle(all, new Random(4));
        StringBuilder b = new StringBuilder();
        for (FileItem i : o.sort(all)) b.append(b.length() == 0 ? "" : " ").append(i.name);
        return b.toString();
    }

    private static FileItem file(String name, long size, long time) {
        return FileItem.file("/" + name, size, time);
    }

    private static FileItem folder(String name, long time) {
        return FileItem.folder("/" + name, time);
    }

    private static FileItem[] files(String names) {
        List<FileItem> all = new ArrayList<>();
        for (String n : names.split(" ")) all.add(file(n, 1, 1));
        return all.toArray(new FileItem[0]);
    }

    @Test
    public void numbersCountAsNumbers() {
        String sorted = "a a1 a2 a2b a10 a10b b";
        Check.same(sorted, names(Order.NORMAL, files(sorted)));
        String zeros = "f1 f01 f001 f2 f02";
        Check.same(zeros, names(Order.NORMAL, files(zeros)));
        String dates = "2024-01-02 2024-01-10 2024-02-01 2024-10-01";
        Check.same(dates, names(Order.NORMAL, files(dates)));
        String long1 = "x12345678901234567890 x12345678901234567891 x112345678901234567890";
        Check.same(long1, names(Order.NORMAL, files(long1)));
    }

    @Test
    public void capitalsAndAccentsDontSplit() {
        String sorted = "Äpfel apple Apricot éclair Eden zebra Zoo";
        Check.same(sorted, names(Order.NORMAL, files(sorted)));
    }

    @Test
    public void namesInTwoWaysStayApart() {
        Check.same("A a", names(Order.NORMAL, files("a A")));
    }

    @Test
    public void foldersComeFirstAlsoTheOtherWayRound() {
        FileItem[] all = {file("a", 5, 30), folder("b", 20), folder("c", 40), file("d", 9, 10)};
        Check.same("b c a d", names(Order.NORMAL, all));
        Check.same("c b d a", names(new Order(Order.By.NAME, true, true), all));
        Check.same("a b c d", names(new Order(Order.By.NAME, false, false), all));
        Check.same("c b a d", names(new Order(Order.By.TIME, false, true), all));
        Check.same("b c d a", names(new Order(Order.By.SIZE, false, true), all));
    }

    @Test
    public void kindsStandTogether() {
        Check.same("b.jpg a.png c.mp4 a.zip", names(new Order(Order.By.KIND, false, true), files("a.zip c.mp4 a.png b.jpg")));
    }

    @Test
    public void comparingIsConsistent() {
        Random r = new Random(7);
        List<String> all = new ArrayList<>();
        String letters = "ab01 2-_9";
        for (int i = 0; i < 300; i++) {
            StringBuilder b = new StringBuilder();
            for (int n = r.nextInt(6); n >= 0; n--) b.append(letters.charAt(r.nextInt(letters.length())));
            all.add(b.toString());
        }
        for (String a : all) {
            for (String b : all) {
                int ab = Order.compare(a, b);
                Check.same(Integer.signum(-ab), Integer.signum(Order.compare(b, a)));
                for (int i = 0; i < 20; i++) {
                    String c = all.get(r.nextInt(all.size()));
                    if (ab < 0 && Order.compare(b, c) < 0) Check.that(Order.compare(a, c) < 0, a + " < " + b + " < " + c);
                }
            }
        }
    }

    @Test
    public void comesBackFromText() {
        for (Order.By by : Order.By.values()) {
            for (int i = 0; i < 4; i++) {
                Order o = new Order(by, i % 2 == 1, i > 1);
                Check.same(o, Order.parse(o.save()));
            }
        }
        Check.same(Order.NORMAL, Order.parse("nonsense"));
        Check.same(Order.NORMAL, Order.parse(null));
    }
}
