package net.topvl.minioffice.word;

import net.topvl.minioffice.core.Util;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/** Very small RTF text extractor (some ".doc" files are really RTF). */
public final class RtfReader {
    private RtfReader() {
    }

    public static boolean isRtf(byte[] d) {
        return d.length > 5 && d[0] == '{' && d[1] == '\\' && d[2] == 'r' && d[3] == 't' && d[4] == 'f';
    }

    public static List<String> paragraphs(byte[] d) {
        Charset cp = Util.charset("windows-1252", Util.legacyCharset());
        String s = new String(d, java.nio.charset.StandardCharsets.ISO_8859_1);
        StringBuilder out = new StringBuilder();
        int depth = 0;
        int skipDepth = -1;
        int ucSkip = 1;
        int pendingSkip = 0;
        int n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c == '{') {
                depth++;
                if (i + 2 < n && s.charAt(i + 1) == '\\' && s.charAt(i + 2) == '*' && skipDepth < 0) skipDepth = depth;
                continue;
            }
            if (c == '}') {
                if (depth == skipDepth) skipDepth = -1;
                depth--;
                continue;
            }
            if (c == '\\') {
                if (i + 1 >= n) break;
                char nx = s.charAt(i + 1);
                if (nx == '\\' || nx == '{' || nx == '}') {
                    if (skipDepth < 0) out.append(nx);
                    i++;
                    continue;
                }
                if (nx == '\'') {
                    if (i + 3 < n && skipDepth < 0) {
                        try {
                            int v = Integer.parseInt(s.substring(i + 2, i + 4), 16);
                            if (pendingSkip > 0) pendingSkip--;
                            else out.append(new String(new byte[]{(byte) v}, cp));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    i += 3;
                    continue;
                }
                if (nx == '~') {
                    if (skipDepth < 0) out.append(' ');
                    i++;
                    continue;
                }
                if (!Character.isLetter(nx)) {
                    i++;
                    continue;
                }
                int j = i + 1;
                while (j < n && Character.isLetter(s.charAt(j))) j++;
                String word = s.substring(i + 1, j);
                int k = j;
                if (k < n && (s.charAt(k) == '-' || Character.isDigit(s.charAt(k)))) {
                    k++;
                    while (k < n && Character.isDigit(s.charAt(k))) k++;
                }
                String num = s.substring(j, k);
                if (k < n && s.charAt(k) == ' ') k++;
                i = k - 1;
                switch (word) {
                    case "fonttbl":
                    case "colortbl":
                    case "stylesheet":
                    case "info":
                    case "pict":
                    case "object":
                    case "header":
                    case "footer":
                    case "listtable":
                    case "listoverridetable":
                    case "rsidtbl":
                    case "themedata":
                    case "datastore":
                    case "latentstyles":
                        if (skipDepth < 0) skipDepth = depth;
                        break;
                    case "par":
                    case "line":
                    case "row":
                        if (skipDepth < 0) out.append('\n');
                        break;
                    case "tab":
                        if (skipDepth < 0) out.append('\t');
                        break;
                    case "cell":
                        if (skipDepth < 0) out.append("  |  ");
                        break;
                    case "uc":
                        try {
                            ucSkip = Integer.parseInt(num);
                        } catch (NumberFormatException ignored) {
                        }
                        break;
                    case "u":
                        if (skipDepth < 0) {
                            try {
                                int v = Integer.parseInt(num);
                                if (v < 0) v += 65536;
                                out.append((char) v);
                                pendingSkip = ucSkip;
                            } catch (NumberFormatException ignored) {
                            }
                        }
                        break;
                    default:
                        break;
                }
                continue;
            }
            if (c == '\r' || c == '\n') continue;
            if (skipDepth >= 0) continue;
            if (pendingSkip > 0) {
                pendingSkip--;
                continue;
            }
            out.append(c);
        }
        List<String> paras = new ArrayList<>();
        for (String line : out.toString().split("\n", -1)) paras.add(line);
        while (!paras.isEmpty() && paras.get(paras.size() - 1).trim().isEmpty()) paras.remove(paras.size() - 1);
        return paras;
    }
}
