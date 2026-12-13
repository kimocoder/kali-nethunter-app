package com.offsec.nethunter.terminal;

/**
 * Streaming boundary scanner for PTY output. PTY chunks split anywhere —
 * mid-sequence, mid-terminator — and the view must never render the rest of
 * a half-received escape as text. The classic leak: bash's window-title set
 * {@code ESC ] 0;root@kali: ~ BEL} arriving at the prompt shows up as the
 * literal string "]0;root@kali: ~" once the leading ESC is dropped.
 *
 * <p>Consumed sequences: CSI ({@code ESC [ params final}, reported to
 * {@link Sink#csi}); string sequences — OSC/DCS/SOS/PM/APC, the openers
 * {@code ESC ] P X ^ _} — swallowed until BEL or the two-byte ST
 * {@code ESC \}, with OSC payloads reported to {@link Sink#osc}; three-byte
 * charset designators ({@code ESC ( B} and friends); and every other two-byte
 * Fe escape ({@code ESC c}, {@code ESC M}, …). An unterminated sequence is
 * buffered whole and re-scanned when the next chunk completes it, so a
 * terminator split across reads (ST arriving as "\u001B" then "\\") never
 * leaks its payload.</p>
 *
 * <p>Pure Java, no Android dependency; callbacks fire synchronously on the
 * feeding thread.</p>
 */
public final class AnsiStreamParser {

    public interface Sink {
        /** Printable text and line breaks, with every escape sequence removed. */
        void text(String run);

        /** A complete CSI: the parameter/intermediate bytes and the final byte. */
        void csi(String params, char finalByte);

        /** A complete OSC with the terminator stripped, e.g. "0;root@kali: ~". */
        void osc(String payload);
    }

    private static final char ESC = '\u001B';
    private static final char BEL = '\u0007';

    private final Sink sink;
    private String carry = "";

    public AnsiStreamParser(Sink sink) {
        this.sink = sink;
    }

    /** Drops the partial sequence buffered from the previous chunk, if any. */
    public void reset() {
        carry = "";
    }

    /** Feed one decoded chunk; emits zero or more sink callbacks, synchronously. */
    public void feed(String chunk) {
        if (chunk == null || chunk.isEmpty()) return;
        String text = carry.isEmpty() ? chunk : carry + chunk;
        carry = "";
        int i = 0;
        int len = text.length();
        while (i < len) {
            int esc = text.indexOf(ESC, i);
            if (esc < 0) {
                sink.text(text.substring(i));
                return;
            }
            if (esc > i) sink.text(text.substring(i, esc));
            if (esc + 1 >= len) { carry = text.substring(esc); return; }
            char second = text.charAt(esc + 1);
            if (second == '[') {
                // CSI: params/intermediates, ended by the first alphabetic final byte.
                int finalAt = -1;
                for (int j = esc + 2; j < len; j++) {
                    char ch = text.charAt(j);
                    if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')) { finalAt = j; break; }
                }
                if (finalAt < 0) { carry = text.substring(esc); return; }
                sink.csi(text.substring(esc + 2, finalAt), text.charAt(finalAt));
                i = finalAt + 1;
            } else if (second == ']' || second == 'P' || second == 'X' || second == '^' || second == '_') {
                // String sequence (OSC title, DCS query response, …): swallow to BEL or ST.
                // A bare ESC inside also ends it defensively — its payload must never
                // reach the screen, whatever nonsense the emitter did with the terminator.
                int j = esc + 2;
                int after = -1;
                while (j < len) {
                    char ch = text.charAt(j);
                    if (ch == BEL) { after = j + 1; break; }
                    if (ch == ESC) {
                        if (j + 1 >= len) break; // possibly the first half of an ST: carry and wait
                        after = (text.charAt(j + 1) == '\\') ? j + 2 : j + 1;
                        break;
                    }
                    j++;
                }
                if (after < 0) { carry = text.substring(esc); return; }
                if (second == ']') sink.osc(text.substring(esc + 2, j));
                i = after;
            } else if (second == '(' || second == ')' || second == '#' || second == '%') {
                if (esc + 2 >= len) { carry = text.substring(esc); return; }
                i = esc + 3; // charset designator: ESC + designator + one more byte
            } else {
                i = esc + 2; // two-byte Fe escape (ESC c reset, ESC M reverse index, …)
            }
        }
    }
}
