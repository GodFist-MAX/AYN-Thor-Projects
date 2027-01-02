package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/** Numbers in sheets look as their format says. */
public final class FiguresTest {
    private static void shows(String wanted, String code, double v) {
        Check.same(wanted, Figures.of(code, Locale.US, false).number(v), code + " of " + v);
    }

    @Test
    public void general() {
        shows("0", "General", 0);
        shows("42", "General", 42);
        shows("-7", "General", -7);
        shows("0.1", "General", 0.1);
        shows("0.3", "General", 0.1 + 0.2);
        shows("1234.5678", "General", 1234.5678);
        shows("3.333333333", "General", 10.0 / 3);
        shows("1.23457E+11", "General", 123456789012.0);
        shows("1.5E-05", "General", 0.000015);
        shows("-1E+20", "General", -1e20);
    }

    @Test
    public void figures() {
        shows("3", "0", 2.5);
        shows("2.50", "0.00", 2.5);
        shows("1,234,567", "#,##0", 1234567);
        shows("1,234.50", "#,##0.00", 1234.5);
        shows("-1,234.50", "#,##0.00", -1234.5);
        shows(".5", "#.##", 0.5);
        shows("0", "#,##0", 0.2);
        shows("50%", "0%", 0.5);
        shows("12.35%", "0.00%", 0.123456);
        shows("007", "000", 7);
        shows("12", "0,", 12345);
        shows("12.3M", "0.0,,\"M\"", 12345678);
        shows("1.005", "0.000", 1.005);
        shows("1.01", "0.00", 1.005);
        shows("€ 3.00", "\"€\" 0.00", 3);
        shows("$5.00", "[$$-409]0.00", 5);
        shows("(5)", "0;(0)", -5);
        shows("none", "0;-0;\"none\"", 0);
        shows("big 200", "[>100]\"big \"0;[<=100]\"small \"0", 200);
        shows("small 20", "[>100]\"big \"0;[<=100]\"small \"0", 20);
        shows("5", "[Red]0", 5);
        shows("1.50E+03", "0.00E+00", 1500);
        shows("1.0E-3", "0.0E+0", 0.001);
        shows("12.3E+3", "##0.0E+0", 12300);
        shows("0.00E+00", "0.00E+00", 0);
    }

    @Test
    public void fractions() {
        shows("1 1/2", "# ?/?", 1.5);
        shows("3/4", "# ?/?", 0.75);
        shows("2", "# ?/?", 2);
        shows("3 1/7", "# ?/?", 3.14159);
        shows("3 1/7", "# ??/??", 3.142857142857143);
    }

    @Test
    public void dates() {
        shows("2027-01-02", "yyyy-mm-dd", 46389);
        shows("1/1/1900", "m/d/yyyy", 1);
        shows("2/28/1900", "m/d/yyyy", 59);
        shows("3/1/1900", "m/d/yyyy", 61);
        shows("2-Jan-27", "d-mmm-yy", 46389);
        shows("Saturday, January 2", "dddd, mmmm d", 46389);
        shows("6:00", "h:mm", 0.25);
        shows("06:00:00", "hh:mm:ss", 46389.25);
        shows("3:30 PM", "h:mm AM/PM", 46389 + 15.5 / 24);
        shows("12:00 AM", "h:mm AM/PM", 46389);
        shows("36:30:00", "[h]:mm:ss", 1.5208333333333333);
        shows("01:30", "mm:ss", 90 / 86400.0);
        shows("01:30.5", "mm:ss.0", 90.5 / 86400.0);
        shows("10:20:30", "h:mm:ss", (10 * 3600 + 20 * 60 + 30) / 86400.0);
        LocalDate first = LocalDate.of(1899, 12, 30);
        Figures f = Figures.of("yyyy-mm-dd", Locale.US, false), old = Figures.of("yyyy-mm-dd", Locale.US, true);
        for (LocalDate d = LocalDate.of(1904, 1, 1); d.getYear() < 2110; d = d.plusDays(1)) {
            long n = ChronoUnit.DAYS.between(first, d);
            Check.same(d.toString(), f.number(n));
            Check.same(d.toString(), old.number(n - 1462));
        }
    }

    @Test
    public void countries() {
        Check.same("1.234,50", Figures.of("#,##0.00", Locale.GERMANY, false).number(1234.5));
        Check.same("0,25", Figures.of("General", Locale.GERMANY, false).number(0.25));
        Check.same("02.01.2027", Figures.of(Figures.code(14, Locale.GERMANY), Locale.GERMANY, false).number(46389));
        Check.same("1/2/2027", Figures.of(Figures.code(14, Locale.US), Locale.US, false).number(46389));
    }

    @Test
    public void textAndNonsense() {
        Check.same("abc", Figures.of("@", Locale.US, false).text("abc"));
        Check.same("> abc", Figures.of("0;0;0;\"> \"@", Locale.US, false).text("abc"));
        Check.same("abc", Figures.of("0.00", Locale.US, false).text("abc"));
        String[] odd = {"", ";", ";;;", "[", "[h", "\"", "\\", "_", "*", "E+", "0E+0/0", "////", "[>]0", "yyyyyyyyyyyyy", "0".repeat(900), "#,".repeat(300), "s.000000000000", "? / ?", "[$", "[>=x]0", "mmmmm", "0/0", "#/0"};
        double[] numbers = {0, 1, -1, 0.5, -0.5, 1e300, -1e300, 1e-300, 46389.123, 2958465.99999, 1e15, Double.NaN, Double.POSITIVE_INFINITY};
        for (String c : odd) for (double v : numbers) Check.that(Figures.of(c, Locale.US, false).number(v) != null, c);
    }
}
