package net.topvl.minioffice;

import net.topvl.minioffice.core.Cfb;
import net.topvl.minioffice.core.Util;
import net.topvl.minioffice.core.ZipPkg;

import java.util.Locale;

/** Supported document kinds and how to detect them. */
public enum FileKind {
    PDF("PDF", 0xFFD93025),
    DOCX("DOC", 0xFF1F6FB5),
    DOC("DOC", 0xFF1F6FB5),
    XLSX("XLS", 0xFF188038),
    XLS("XLS", 0xFF188038),
    CSV("CSV", 0xFF188038),
    PPTX("PPT", 0xFFE8710A),
    PPT("PPT", 0xFFE8710A),
    EPUB("BOOK", 0xFF8E44AD),
    FB2("BOOK", 0xFF8E44AD),
    MOBI("BOOK", 0xFF8E44AD),
    TEXT("TXT", 0xFF5F6368),
    HTML("HTML", 0xFF5F6368),
    UNKNOWN("?", 0xFF5F6368);

    public final String label;
    public final int color;

    FileKind(String label, int color) {
        this.label = label;
        this.color = color;
    }

    public static FileKind fromName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".fb2.zip")) return FB2;
        switch (Util.ext(n)) {
            case "pdf":
                return PDF;
            case "docx":
            case "docm":
            case "dotx":
            case "dotm":
                return DOCX;
            case "doc":
            case "dot":
            case "rtf":
                return DOC;
            case "xlsx":
            case "xlsm":
            case "xltx":
            case "xltm":
                return XLSX;
            case "xls":
            case "xlt":
                return XLS;
            case "csv":
            case "tsv":
                return CSV;
            case "pptx":
            case "pptm":
            case "ppsx":
            case "ppsm":
            case "potx":
                return PPTX;
            case "ppt":
            case "pps":
            case "pot":
                return PPT;
            case "epub":
                return EPUB;
            case "fb2":
                return FB2;
            case "mobi":
            case "azw":
            case "azw3":
            case "prc":
            case "pdb":
                return MOBI;
            case "txt":
            case "text":
            case "md":
            case "markdown":
            case "log":
            case "ini":
            case "json":
            case "xml":
            case "srt":
                return TEXT;
            case "html":
            case "htm":
            case "xhtml":
                return HTML;
            default:
                return UNKNOWN;
        }
    }

    public static FileKind fromMime(String mime) {
        if (mime == null) return UNKNOWN;
        mime = mime.toLowerCase(Locale.ROOT);
        if (mime.equals("application/pdf")) return PDF;
        if (mime.contains("wordprocessingml") || mime.contains("ms-word.document")) return DOCX;
        if (mime.equals("application/msword") || mime.contains("rtf")) return DOC;
        if (mime.contains("spreadsheetml") || mime.contains("ms-excel.sheet")) return XLSX;
        if (mime.equals("application/vnd.ms-excel")) return XLS;
        if (mime.contains("csv") || mime.contains("tab-separated")) return CSV;
        if (mime.contains("presentationml")) return PPTX;
        if (mime.equals("application/vnd.ms-powerpoint")) return PPT;
        if (mime.equals("application/epub+zip")) return EPUB;
        if (mime.contains("fictionbook")) return FB2;
        if (mime.contains("mobipocket") || mime.contains("amazon")) return MOBI;
        if (mime.equals("text/html")) return HTML;
        if (mime.startsWith("text/")) return TEXT;
        return UNKNOWN;
    }

    /** Detect from content when name and MIME type are not conclusive. */
    public static FileKind sniff(byte[] d) {
        if (d == null || d.length < 8) return UNKNOWN;
        if (d[0] == '%' && d[1] == 'P' && d[2] == 'D' && d[3] == 'F') return PDF;
        if (d.length > 68 && d[60] == 'B' && d[61] == 'O' && d[62] == 'O' && d[63] == 'K' && d[64] == 'M' && d[65] == 'O' && d[66] == 'B' && d[67] == 'I')
            return MOBI;
        if (ZipPkg.isZip(d)) {
            try {
                ZipPkg z = ZipPkg.read(d);
                if (z.has("word/document.xml")) return DOCX;
                if (z.has("xl/workbook.xml")) return XLSX;
                if (z.has("ppt/presentation.xml")) return PPTX;
                if (z.has("META-INF/container.xml")) return EPUB;
                for (String k : z.entries.keySet()) if (k.toLowerCase(Locale.ROOT).endsWith(".fb2")) return FB2;
            } catch (Exception ignored) {
            }
            return UNKNOWN;
        }
        if (Cfb.isCfb(d)) {
            try {
                Cfb c = new Cfb(d);
                for (Cfb.Entry e : c.entries()) {
                    if (e.name.equalsIgnoreCase("WordDocument")) return DOC;
                    if (e.name.equalsIgnoreCase("Workbook") || e.name.equalsIgnoreCase("Book")) return XLS;
                    if (e.name.equalsIgnoreCase("PowerPoint Document")) return PPT;
                }
            } catch (Exception ignored) {
            }
            return UNKNOWN;
        }
        String head = new String(d, 0, Math.min(d.length, 512)).toLowerCase(Locale.ROOT);
        if (head.startsWith("{\\rtf")) return DOC;
        if (head.contains("<fictionbook")) return FB2;
        if (head.contains("<html") || head.contains("<!doctype html")) return HTML;
        // Mostly printable → text
        int bad = 0, n = Math.min(d.length, 4096);
        for (int i = 0; i < n; i++) {
            int b = d[i] & 0xFF;
            if (b < 9 || (b > 13 && b < 32 && b != 27)) bad++;
        }
        return bad * 50 < n ? TEXT : UNKNOWN;
    }

    /** True for kinds whose content signature is unambiguous (containers, PDF, ebooks). */
    public boolean isStrong() {
        switch (this) {
            case PDF:
            case DOCX:
            case DOC:
            case XLSX:
            case XLS:
            case PPTX:
            case PPT:
            case EPUB:
            case FB2:
            case MOBI:
                return true;
            default:
                return false;
        }
    }

    /** Pick the kind: a clear content signature wins over the file name, which wins over the MIME type. */
    public static FileKind decide(FileKind byName, FileKind byMime, FileKind sniffed) {
        if (sniffed != null && sniffed.isStrong()) {
            return sniffed;
        }
        if (byName != UNKNOWN) return byName;
        if (byMime != UNKNOWN) return byMime;
        return sniffed == null ? UNKNOWN : sniffed;
    }

    public Class<?> activity() {
        switch (this) {
            case PDF:
                return PdfActivity.class;
            case XLSX:
            case XLS:
            case CSV:
                return SheetActivity.class;
            case EPUB:
                return BookActivity.class;
            default:
                return DocViewerActivity.class;
        }
    }
}
