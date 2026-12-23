package com.zfile.app.media;

import android.text.Spannable;
import android.text.style.ForegroundColorSpan;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Very small syntax colouring for the editor: strings, comments, numbers and keywords.
 *
 * <p>Uses one combined single-pass regex ordered by precedence so comments inside strings
 * stay strings, and keywords/numbers inside comments or strings stay untouched.
 */
public final class Highlighter {

    private static final int DARK_COMMENT = 0xFF6A9955;
    private static final int DARK_STRING = 0xFFCE9178;
    private static final int DARK_NUMBER = 0xFFB5CEA8;
    private static final int DARK_KEYWORD = 0xFF569CD6;

    private static final int LIGHT_COMMENT = 0xFF008000;
    private static final int LIGHT_STRING = 0xFFA31515;
    private static final int LIGHT_NUMBER = 0xFF098658;
    private static final int LIGHT_KEYWORD = 0xFF0000FF;

    private static final Pattern TOKEN = Pattern.compile(
            "(/\\*.*?\\*/)"                                                 // 1: block comment
                    + "|(//[^\\n]*|#[^\\n]*)"                               // 2: line comment
                    + "|(\"(?:[^\"\\\\\\n]|\\\\.)*\"|'(?:[^'\\\\\\n]|\\\\.)*')" // 3: string
                    + "|(\\b\\d+(?:\\.\\d+)?\\b)"                           // 4: number
                    + "|(\\b(?:public|private|protected|static|final|class|interface|enum|void|"
                    + "int|long|boolean|String|if|else|for|while|return|new|import|package|try|"
                    + "catch|def|function|const|let|var|fun|val|null|true|false|None|True|False)\\b)",
            Pattern.DOTALL);

    private Highlighter() {
    }

    /** True when this name should get colours at all. */
    public static boolean supported(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".java") || n.endsWith(".kt") || n.endsWith(".js") || n.endsWith(".ts")
                || n.endsWith(".py") || n.endsWith(".json") || n.endsWith(".xml")
                || n.endsWith(".html") || n.endsWith(".css") || n.endsWith(".c")
                || n.endsWith(".h") || n.endsWith(".cpp") || n.endsWith(".go")
                || n.endsWith(".rs") || n.endsWith(".sh") || n.endsWith(".gradle")
                || n.endsWith(".yml") || n.endsWith(".yaml") || n.endsWith(".md");
    }

    /** Paints the buffer in place using the dark palette; spans are cleared first. */
    public static void apply(Spannable text, String name) {
        apply(text, name, true);
    }

    /** Paints the buffer in place with a light or dark palette; spans are cleared first. */
    public static void apply(Spannable text, String name, boolean dark) {
        for (ForegroundColorSpan s : text.getSpans(0, text.length(), ForegroundColorSpan.class)) {
            text.removeSpan(s);
        }
        if (!supported(name) || text.length() > 400_000) {
            return;
        }
        int comment = dark ? DARK_COMMENT : LIGHT_COMMENT;
        int string = dark ? DARK_STRING : LIGHT_STRING;
        int number = dark ? DARK_NUMBER : LIGHT_NUMBER;
        int keyword = dark ? DARK_KEYWORD : LIGHT_KEYWORD;

        Matcher m = TOKEN.matcher(text.toString());
        while (m.find()) {
            int color;
            if (m.start(1) >= 0 || m.start(2) >= 0) {
                color = comment;
            } else if (m.start(3) >= 0) {
                color = string;
            } else if (m.start(4) >= 0) {
                color = number;
            } else {
                color = keyword;
            }
            text.setSpan(new ForegroundColorSpan(color), m.start(), m.end(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    /** Unused hook kept for callers that want a plain colour. */
    static int colorOf(int which) {
        switch (which) {
            case 0:
                return DARK_COMMENT;
            case 1:
                return DARK_STRING;
            case 2:
                return DARK_NUMBER;
            default:
                return DARK_KEYWORD;
        }
    }
}
