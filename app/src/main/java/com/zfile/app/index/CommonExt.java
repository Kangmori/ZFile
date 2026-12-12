package com.zfile.app.index;

import java.util.Locale;

/**
 * Extensions worth having in the index.
 *
 * <p>A phone holds tens of thousands of cache blobs, thumbnails and dat files; indexing
 * all of them makes search noisy without making it more useful. This list aims at what a
 * person actually goes looking for, including the packages that messengers and browsers
 * drop into their private {@code Android/data/<pkg>} folders.
 */
public final class CommonExt {

    private static final String[] EXT = {
            // archives
            "zip", "7z", "rar", "tar", "gz", "tgz", "bz2", "tbz", "tbz2", "xz", "txz", "zst",
            "tzst", "lz4", "lzma", "z", "cab", "arj", "lzh", "iso", "img", "001", "002", "003",
            "r00", "r01", "part1", "part2", "split",
            // installers
            "apk", "apks", "xapk", "apkm", "aab", "obb",
            // images
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "tif", "tiff",
            "svg", "ico", "raw", "dng", "cr2", "nef", "arw", "psd", "xcf",
            // video
            "mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "mpg", "mpeg", "ts",
            "m2ts", "3gp", "rmvb", "rm", "vob", "mts",
            // audio
            "mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma", "ape", "aiff", "alac",
            "mid", "midi", "amr", "m4b", "dsf", "dff",
            // documents
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "markdown", "rtf",
            "odt", "ods", "odp", "epub", "mobi", "azw", "azw3", "fb2", "djvu", "chm", "csv",
            "tsv", "json", "xml", "yml", "yaml", "html", "htm", "xhtml", "tex", "srt", "ass",
            "vtt", "lrc", "nfo", "vcf", "ics",
            // code and config
            "sh", "bash", "zsh", "py", "js", "mjs", "cjs", "ts", "jsx", "tsx", "java", "kt",
            "kts", "c", "h", "cpp", "hpp", "cc", "cxx", "cs", "go", "rs", "rb", "php", "pl",
            "lua", "sql", "gradle", "pro", "mk", "cmake", "bat", "cmd", "ps1", "ini", "conf",
            "cfg", "properties", "toml", "env", "smali", "patch", "diff", "gitignore",
            // data / misc
            "db", "sqlite", "sqlite3", "realm", "torrent", "gpx", "kml", "kmz", "log", "bak",
            "ttf", "otf", "woff", "woff2",
    };

    private static final java.util.HashSet<String> SET = new java.util.HashSet<>();

    static {
        for (String e : EXT) {
            SET.add(e);
        }
    }

    private CommonExt() {
    }

    /** True when the file name carries an extension worth indexing. */
    public static boolean interesting(String name) {
        if (name == null || name.isEmpty() || name.charAt(0) == '.') {
            return false;
        }
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return false;
        }
        return SET.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }
}
