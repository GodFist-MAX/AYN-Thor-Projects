package dev.crossbeat.core;

import java.nio.charset.Charset;
import java.util.Arrays;

/** Texts from before everyone used UTF-8. */
final class EncodingTest extends Test {
    private static final String LATIN = "[00:01.00]Paper boats\n[00:04.00]go by\n";

    private static void reads(String text, String... charsets) {
        for (String c : charsets) eq(text, Encoding.decode(text.getBytes(Charset.forName(c))));
    }

    void theMarkOrTheZerosTellUnicode() {
        String text = LATIN + "[00:07.00]\u7d19\u306e\u821f \ubc30 \u00e9 \ud83d\udea3";
        reads(text, "UTF-8", "UTF-16", "UTF-16LE", "UTF-16BE");
        for (String c : new String[]{"UTF-8", "UTF-16LE", "UTF-16BE"}) eq(text, Encoding.decode(("\ufeff" + text).getBytes(Charset.forName(c))));
        reads(LATIN, "US-ASCII", "UTF-16LE");
        eq("", Encoding.decode(new byte[0]));
        eq("a", Encoding.decode(utf8("a")));
        // One broken byte doesn't make it another encoding.
        byte[] data = utf8("[00:01.00]" + "\u7d19\u306e\u821f\u304c\u5ddd\u3092\u3086\u304f".repeat(20));
        eq("[00:01.00]\u7d19\u306e\u821f", Encoding.decode(Arrays.copyOf(data, data.length - 1)).substring(0, 13));
    }

    void olderEncodingsAreGuessed() {
        reads("[00:01.00]\u7d19\u306e\u821f\u304c\u5ddd\u3092\u3086\u304f\n[00:05.00]\u671d\u306e\u5149\u304c\u7a93\u306b\u3068\u3069\u304f\n[00:09.00]\u3086\u3089\u3086\u3089 baby", "Shift_JIS");
        reads("[00:01.00]\u30ab\u30df\u30ce\u30d5\u30cd\n[00:05.00]\u30a2\u30b5\u30ce\u30d2\u30ab\u30ea", "Shift_JIS");
        reads("[00:01.00]\uc885\uc774\ubc30\uac00 \uc9c0\ub098\uac00\ub124\n[00:05.00]\uc544\uce68 \ube5b\uc774 \ucc3d\ubb38\uc5d0 \ub2ff\ub124\n[00:09.00]oh my love", "EUC-KR");
        reads("[00:01.00]\u7eb8\u8239\u6162\u6162\u6f02\u8fc7\u5c0f\u6cb3\n[00:05.00]\u6e05\u6668\u7684\u5149\u7167\u8fdb\u7a97\u6765\n[00:09.00]\u6211\u5728\u8fd9\u91cc\u7b49\u4f60", "GB18030");
        reads("[00:01.00]\u7d19\u8239\u6162\u6162\u6f02\u904e\u5c0f\u6cb3\n[00:05.00]\u6e05\u6668\u7684\u5149\u7167\u9032\u7a97\u4f86\n[00:09.00]\u6211\u5728\u9019\u88e1\u7b49\u4f60", "Big5");
        reads("[00:01.00]F\u00fcr dich f\u00e4hrt ein sch\u00f6nes Schiff\n[00:05.00]\u00dcber den gr\u00fcnen Fluss", "windows-1252");
        reads("[00:01.00]Le bateau a \u00e9t\u00e9 oubli\u00e9\n[00:05.00]L\u00e0 o\u00f9 na\u00eet l\u2019\u00e9t\u00e9", "windows-1252");
        reads("[00:01.00]\u0411\u0443\u043c\u0430\u0436\u043d\u044b\u0439 \u043a\u043e\u0440\u0430\u0431\u043b\u0438\u043a \u043f\u043b\u044b\u0432\u0451\u0442\n[00:05.00]\u0423\u0442\u0440\u0435\u043d\u043d\u0438\u0439 \u0441\u0432\u0435\u0442 \u0432 \u043c\u043e\u0451\u043c \u043e\u043a\u043d\u0435", "windows-1251");
    }
}
