package com.zfile.app;

import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import java.io.File;
import java.util.Locale;

/** Decides what counts as a text file and routes it to {@link TextActivity}. */
public final class TextEditor {

    private static final String[] TEXT_EXT = {
            ".txt", ".md", ".markdown", ".log", ".json", ".xml", ".yml", ".yaml", ".ini",
            ".conf", ".cfg", ".properties", ".toml", ".csv", ".tsv", ".sh", ".bash", ".zsh",
            ".py", ".js", ".ts", ".jsx", ".tsx", ".java", ".kt", ".kts", ".c", ".h", ".cpp",
            ".hpp", ".cc", ".cs", ".go", ".rs", ".rb", ".php", ".pl", ".lua", ".sql", ".html",
            ".htm", ".css", ".scss", ".gradle", ".pro", ".mk", ".cmake", ".bat", ".ps1",
            ".smali", ".srt", ".ass", ".vtt", ".gitignore", ".env", ".editorconfig",
    };

    /** Files above this size are never opened in the editor. */
    public static final long MAX_BYTES = 4L * 1024 * 1024;

    private TextEditor() {
    }

    public static boolean isText(String name) {
        if (name == null) {
            return false;
        }
        String n = name.toLowerCase(Locale.ROOT);
        for (String e : TEXT_EXT) {
            if (n.endsWith(e)) {
                return true;
            }
        }
        // extension-less names such as Makefile, Dockerfile, hosts
        return !n.contains(".");
    }

    public static boolean open(Context ctx, String path, String name) {
        String shown = name != null ? name
                : (path == null ? "" : new File(path).getName());
        if (!isText(shown)) {
            return false;
        }
        File f = path == null ? null : new File(path);
        if (f != null && f.isFile() && f.length() > MAX_BYTES) {
            Toast.makeText(ctx, ctx.getString(R.string.file_too_large), Toast.LENGTH_SHORT).show();
            return true;
        }
        Intent i = new Intent(ctx, TextActivity.class);
        i.putExtra(TextActivity.EXTRA_PATH, path);
        ctx.startActivity(i);
        return true;
    }
}
