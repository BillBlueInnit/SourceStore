package org.sourcestore.android;

import android.os.Build;

import java.nio.charset.Charset;
import java.util.Locale;

/** Lightweight Chinese full-pinyin and initial-letter indexer with API 29+ ICU and GBK fallback. */
final class Pinyin {
    private static final Charset GBK;
    private static final int[] SEC_POS = {
            1601, 1637, 1833, 2078, 2274, 2302, 2433, 2594, 2787,
            3106, 3212, 3472, 3635, 3722, 3730, 3858, 4027, 4086,
            4390, 4558, 4684, 4925, 5249, 5590
    };
    private static final char[] FIRST_LETTERS = {
            'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'j', 'k', 'l', 'm',
            'n', 'o', 'p', 'q', 'r', 's', 't', 'w', 'x', 'y', 'z'
    };

    static {
        Charset gbk = null;
        try {
            gbk = Charset.forName("GBK");
        } catch (Exception ignored) {
        }
        GBK = gbk;
    }

    record Index(String lower, String full, String initials) {}

    static Index index(String text) {
        if (text == null || text.isEmpty()) return new Index("", "", "");
        String lower = text.toLowerCase(Locale.ROOT);
        StringBuilder full = new StringBuilder(text.length() * 3);
        StringBuilder initials = new StringBuilder(text.length());
        String icu = transliterateIcu(text);
        if (icu != null) {
            boolean newWord = true;
            for (int i = 0; i < icu.length(); i++) {
                char c = Character.toLowerCase(icu.charAt(i));
                if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                    full.append(c);
                    if (newWord) {
                        initials.append(c);
                        newWord = false;
                    }
                } else {
                    newWord = true;
                }
            }
        } else {
            boolean newWord = true;
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (ch < 128) {
                    char lc = Character.toLowerCase(ch);
                    if ((lc >= 'a' && lc <= 'z') || (lc >= '0' && lc <= '9')) {
                        full.append(lc);
                        if (newWord) {
                            initials.append(lc);
                            newWord = false;
                        }
                    } else {
                        newWord = true;
                    }
                } else {
                    char letter = gbkInitial(ch);
                    if (letter != 0) {
                        full.append(letter);
                        initials.append(letter);
                    }
                    newWord = true;
                }
            }
        }
        return new Index(lower, full.toString(), initials.toString());
    }

    /** Returns match rank (>0 means matched; higher is more relevant). */
    static int matchScore(Index name, Index publisher, String packageName, String query) {
        if (query == null || query.isEmpty()) return 0;
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return 0;
        String compact = q.replace(" ", "");
        if (name.lower().equals(q)) return 100;
        if (name.lower().startsWith(q)) return 90;
        if (name.lower().contains(q)) return 80;
        if (name.initials().equals(compact)) return 75;
        if (name.initials().startsWith(compact)) return 70;
        if (name.full().startsWith(compact)) return 65;
        if (name.initials().contains(compact)) return 55;
        if (name.full().contains(compact)) return 50;
        String pkg = packageName.toLowerCase(Locale.ROOT);
        if (pkg.contains(compact)) return 40;
        if (publisher.lower().contains(q) || publisher.initials().contains(compact) || publisher.full().contains(compact)) {
            return 30;
        }
        return 0;
    }

    private static String transliterateIcu(String text) {
        if (Build.VERSION.SDK_INT < 29) return null;
        try {
            // Insert spaces around CJK ideographs so each Hanzi becomes a separate syllable token.
            StringBuilder spaced = new StringBuilder(text.length() * 2);
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (isCjk(c)) spaced.append(' ').append(c).append(' ');
                else spaced.append(c);
            }
            var t = android.icu.text.Transliterator.getInstance("Han-Latin/Names; NFD; [:Nonspacing Mark:] Remove; NFC");
            return t.transliterate(spaced.toString());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isCjk(char c) {
        return (c >= '\u4E00' && c <= '\u9FFF') || (c >= '\u3400' && c <= '\u4DBF');
    }

    private static char gbkInitial(char ch) {
        if (GBK == null || !isCjk(ch)) return 0;
        byte[] bytes = String.valueOf(ch).getBytes(GBK);
        if (bytes.length != 2) return 0;
        int sec = (bytes[0] & 0xFF) - 160;
        int pos = (bytes[1] & 0xFF) - 160;
        int code = sec * 100 + pos;
        if (code < 1601 || code >= 5590) return 0;
        for (int i = 0; i < FIRST_LETTERS.length; i++) {
            if (code >= SEC_POS[i] && code < SEC_POS[i + 1]) return FIRST_LETTERS[i];
        }
        return 0;
    }
}
