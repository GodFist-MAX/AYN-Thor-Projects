package dev.crossbeat.core;

/**
 * Writes Korean in Latin letters, in the Revised Romanization: "neoneun eopseo". It writes what is said and not each
 * letter, because where two syllables meet, their sounds change each other. That's done within a word and not across a
 * space, and doubled sounds that aren't spelled that way stay single, both as the standard has it.
 */
final class Korean {
    private static final String[] STARTS = {"g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h"};
    private static final String[] VOWELS = {"a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we",
            "wi", "yu", "eu", "ui", "i"};
    /** The consonants under the vowel, by their place in Unicode. */
    private static final String ENDS = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ";
    /** What they sound like at the end of a word or before another consonant. */
    private static final String[] CLOSED = {"", "k", "k", "k", "n", "n", "n", "t", "l", "k", "m", "l", "l", "l", "p", "l", "m", "p", "p", "t", "t",
            "ng", "t", "t", "k", "t", "p", "t"};
    /** Before a vowel, the last one moves over to it. This is what stays, and then what moves. */
    private static final String[] STAYS = {"", "", "", "k", "", "n", "", "", "", "l", "l", "l", "l", "l", "l", "", "", "", "p", "", "", "ng", "",
            "", "", "", "", ""};
    private static final String[] MOVES = {"", "g", "kk", "s", "n", "j", "n", "d", "r", "g", "m", "b", "s", "t", "p", "r", "m", "b", "s", "s", "ss",
            "", "j", "ch", "k", "t", "p", ""};

    /** Words that aren't said as the rules have it, spelled as they're said. */
    private static final String[] SPELLINGS = {"꽃잎", "꼰닙", "나뭇잎", "나문닙", "풀잎", "풀립", "한여름", "한녀름", "맛없", "마덥", "서울역", "서울력"};

    private Korean() {
    }

    static String romaja(String line) {
        for (int i = 0; i < SPELLINGS.length; i += 2) line = line.replace(SPELLINGS[i], SPELLINGS[i + 1]);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i), before = i == 0 ? 0 : line.charAt(i - 1), after = i + 1 == line.length() ? 0 : line.charAt(i + 1);
            if (!is(c)) {
                out.append(c);
                continue;
            }
            if (!is(before)) out.append(STARTS[start(c)]);
            out.append(VOWELS[vowel(c)]).append(is(after) ? between(c, after) : closed(c));
        }
        return out.toString();
    }

    private static boolean is(char c) {
        return c >= '가' && c <= '힣';
    }

    private static int start(char c) {
        return (c - '가') / 588;
    }

    private static int vowel(char c) {
        return (c - '가') % 588 / 28;
    }

    private static char end(char c) {
        return ENDS.charAt((c - '가') % 28);
    }

    private static String closed(char c) {
        return c == '밟' ? "p" : CLOSED[(c - '가') % 28];
    }

    /** All consonants between the vowels of two syllables. */
    private static String between(char a, char b) {
        char end = end(a);
        String start = STARTS[start(b)], closed = closed(a), stays = STAYS[(a - '가') % 28];
        if (start.isEmpty()) {
            boolean soft = VOWELS[vowel(b)].equals("i") || VOWELS[vowel(b)].equals("yeo");
            if (soft && "ㄷㅌㄾ".indexOf(end) >= 0) return stays + (end == 'ㄷ' ? "j" : "ch");
            return stays + MOVES[(a - '가') % 28];
        }
        if ("ㅎㄶㅀ".indexOf(end) >= 0) {
            String rest = end == 'ㄶ' ? "n" : end == 'ㅀ' ? "l" : "";
            switch (start) {
                case "g": return rest + "k";
                case "d": return rest + "t";
                case "b": return rest + "p";
                case "j": return rest + "ch";
                case "n": return end == 'ㅀ' ? "ll" : "nn";
                default: return rest + start;
            }
        }
        if (start.equals("h")) {
            // After a noun the h is written: 생각해 is "saenggakhae". In a verb's ending it isn't: 막혀 is "makyeo".
            boolean ending = "히힌힐힘힙혀혔".indexOf(b) >= 0;
            if (ending && "ㄷㅈㄵ".indexOf(end) >= 0) return stays + "ch";
            if (ending && "ㄱㄲㄺㅂㅍㄼ".indexOf(end) >= 0) return stays + ("ㅂㅍㄼ".indexOf(end) >= 0 ? "p" : "k");
            return closed.equals("t") ? "t" : closed + "h";
        }
        if (end == 'ㄺ' && start.equals("g")) closed = "l";
        if (start.equals("r")) start = closed.isEmpty() ? "r" : closed.equals("l") || closed.equals("n") ? "l" : "n";
        if (start.equals("l") || start.equals("n") && closed.equals("l")) return "ll";
        if (start.equals("n") || start.equals("m")) closed = closed.equals("k") ? "ng" : closed.equals("t") ? "n" : closed.equals("p") ? "m" : closed;
        return closed + start;
    }
}
