package ps.reso.instaeclipse.utils.update;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BulletSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.URLSpan;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A11 §6: renders a small, safe Markdown subset of untrusted release notes as Spans. No HTML is
 * interpreted, no images are loaded, no WebView is used; only https links become clickable.
 * Supported: #/##/### headings, "- " / "* " bullets, **bold**, `code`, [text](https://...).
 */
public final class SafeMarkdown {
    private SafeMarkdown() {}

    public enum Kind { TEXT, BOLD, CODE, LINK }

    /** Inline run; {@code url} is set only for LINK and is always https. */
    public static final class Run {
        public final Kind kind; public final String text; public final String url;
        Run(Kind k, String t, String u) { kind = k; text = t; url = u; }
        @Override public String toString() { return kind + "(" + text + (url != null ? " -> " + url : "") + ")"; }
    }

    private static final Pattern INLINE = Pattern.compile(
            "\\*\\*(.+?)\\*\\*|`([^`]+)`|\\[([^\\]]+)\\]\\(([^)\\s]+)\\)|!\\[([^\\]]*)\\]\\(([^)\\s]+)\\)");

    /** Pure inline tokenizer (unit-tested on the JVM). */
    public static List<Run> inline(String s) {
        List<Run> out = new ArrayList<>();
        if (s == null) return out;
        Matcher m = INLINE.matcher(s);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) out.add(new Run(Kind.TEXT, s.substring(last, m.start()), null));
            if (m.group(1) != null) out.add(new Run(Kind.BOLD, m.group(1), null));
            else if (m.group(2) != null) out.add(new Run(Kind.CODE, m.group(2), null));
            else if (m.group(3) != null) {
                if (UrlPolicy.isSafeExternalLink(m.group(4))) out.add(new Run(Kind.LINK, m.group(3), m.group(4)));
                else out.add(new Run(Kind.TEXT, m.group(3), null));
            } else out.add(new Run(Kind.TEXT, m.group(5) == null ? "" : m.group(5), null)); // image: alt text only, never loaded
            last = m.end();
        }
        if (last < s.length()) out.add(new Run(Kind.TEXT, s.substring(last), null));
        return out;
    }

    /**
     * Joins wrapped plain-text lines into logical lines (paragraphs), so an inline
     * span opened on one physical line - e.g. {@code **Not} - still closes on the
     * next. Headings, bullets, fences and blank lines stay separate logical lines.
     * Pure string work, unit-tested on the JVM.
     */
    static List<String> logicalLines(String markdown) {
        List<String> out = new ArrayList<>();
        if (markdown == null) return out;
        StringBuilder paragraph = new StringBuilder();
        boolean inFence = false;
        for (String raw : markdown.replace("\r", "").split("\n", -1)) {
            String t = raw.trim();
            if (t.startsWith("```")) {
                if (paragraph.length() > 0) { out.add(paragraph.toString()); paragraph.setLength(0); }
                inFence = !inFence;
                out.add(raw);
                continue;
            }
            if (inFence) {
                out.add(raw);
                continue;
            }
            if (t.isEmpty()) {
                if (paragraph.length() > 0) { out.add(paragraph.toString()); paragraph.setLength(0); }
                out.add("");
                continue;
            }
            int level = 0;
            while (level < t.length() && level < 6 && t.charAt(level) == '#') level++;
            boolean heading = level > 0 && level < t.length() && t.charAt(level) == ' ';
            boolean bullet = t.startsWith("- ") || t.startsWith("* ") || t.startsWith("+ ");
            if (heading || bullet) {
                if (paragraph.length() > 0) { out.add(paragraph.toString()); paragraph.setLength(0); }
                out.add(raw);
            } else {
                if (paragraph.length() > 0) paragraph.append(' ');
                paragraph.append(t);
            }
        }
        if (paragraph.length() > 0) out.add(paragraph.toString());
        return out;
    }

    public static CharSequence render(String markdown, int bulletGapPx) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        if (markdown == null) return sb;
        String[] lines = logicalLines(markdown).toArray(new String[0]);
        boolean inFence = false;
        for (String raw : lines) {
            String line = raw;
            if (line.trim().startsWith("```")) { inFence = !inFence; continue; }
            int start = sb.length();
            if (inFence) {
                sb.append(line).append('\n');
                sb.setSpan(new TypefaceSpan("monospace"), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                continue;
            }
            String t = line.trim();
            int level = 0;
            while (level < t.length() && level < 6 && t.charAt(level) == '#') level++;
            if (level > 0 && level < t.length() && t.charAt(level) == ' ') {
                appendInline(sb, t.substring(level + 1));
                sb.setSpan(new StyleSpan(Typeface.BOLD), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new RelativeSizeSpan(level == 1 ? 1.25f : level == 2 ? 1.15f : 1.05f), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.append('\n');
            } else if (t.startsWith("- ") || t.startsWith("* ") || t.startsWith("+ ")) {
                appendInline(sb, t.substring(2));
                sb.append('\n');
                sb.setSpan(new BulletSpan(bulletGapPx), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                appendInline(sb, line);
                sb.append('\n');
            }
        }
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '\n') sb.delete(sb.length() - 1, sb.length());
        return sb;
    }

    private static void appendInline(SpannableStringBuilder sb, String s) {
        for (Run r : inline(s)) {
            int a = sb.length();
            sb.append(r.text);
            int b = sb.length();
            switch (r.kind) {
                case BOLD: sb.setSpan(new StyleSpan(Typeface.BOLD), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); break;
                case CODE: sb.setSpan(new TypefaceSpan("monospace"), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); break;
                case LINK: sb.setSpan(new URLSpan(r.url), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); break;
                default: break;
            }
        }
    }
}
