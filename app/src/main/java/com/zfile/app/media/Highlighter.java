package com.zfile.app.media;

import android.graphics.Color;
import android.text.Spannable;
import android.text.style.ForegroundColorSpan;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Very small syntax colouring for the editor: strings, comments and numbers.
 *
 * <p>Deliberately simple — a handful of regexes applied to the whole buffer. It runs after a
 * pause in typing rather than on every keystroke, so it never fights the cursor.
 */
public final class Highlighter {

    private static final int COMMENT = 0xFF6A9955;
    private static final int STRING = 0xFFCE9178;
    private static final int NUMBER = 0xFFB5CEA8;
    private static final int KEYWORD = 0xFF569CD6;

    private static final Pattern STRINGS = Pattern.compile("\"([^\"\\\\\\n]|\\\\.)*\"|'([^'\\\\\\n]|\\\\.)*'");
    private static final Pattern LINE_COMMENT = Pattern.compile("//[^\\n]*|#[^\\n]*");
    private static final Pattern BLOCK_COMMENT = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern NUMBERS = Pattern.compile("\\b\\d+(\\.\\d+)?\\b");
    private static final Pattern KEYWORDS = Pattern.compile(
            "\\b(public|private|protected|static|final|class|interface|enum|void|int|long|"
                    + "boolean|String|if|else|for|while|return|new|import|package|try|catch|"
                    + "def|function|const|let|var|fun|val|null|true|false|None|True|False)\\b");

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

    /** Paints the buffer in place; spans are cleared first. */
    public static void apply(Spannable text, String name) {
        for (ForegroundColorSpan s : text.getSpans(0, text.length(), ForegroundColorSpan.class)) {
            text.removeSpan(s);
        }
        if (!supported(name) || text.length() > 400_000) {
            return;
        }
        String body = text.toString();
        paint(text, BLOCK_COMMENT.matcher(body), COMMENT);
        paint(text, LINE_COMMENT.matcher(body), COMMENT);
        paint(text, STRINGS.matcher(body), STRING);
        paint(text, NUMBERS.matcher(body), NUMBER);
        paint(text, KEYWORDS.matcher(body), KEYWORD);
    }

    private static void paint(Spannable text, Matcher m, int color) {
        while (m.find()) {
            text.setSpan(new ForegroundColorSpan(color), m.start(), m.end(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    /** Unused hook kept for callers that want a plain colour. */
    static int colorOf(int which) {
        switch (which) {
            case 0:
                return COMMENT;
            case 1:
                return STRING;
            case 2:
                return NUMBER;
            default:
                return KEYWORD;
        }
    }
}
