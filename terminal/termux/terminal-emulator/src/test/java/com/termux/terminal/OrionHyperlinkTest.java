package com.termux.terminal;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class OrionHyperlinkTest {
    private static final String URL = "https://example.org/a;b";
    private static final String OPEN = "\033]8;id=one;" + URL + "\033\\";
    private static final String CLOSE = "\033]8;;\007";

    private static void type(TerminalEmulator emulator, String input) {
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        emulator.append(bytes, bytes.length);
    }

    @Test public void wrappedWideAnchorsScrollAndEraseWithTheirGlyphs() {
        TerminalEmulator emulator = new TerminalEmulator(new Output(), 5, 2, 8, 16, 128, null);
        TerminalBuffer screen = emulator.getScreen();
        type(emulator, "abc" + OPEN + "D界e" + CLOSE + "\r\n!");
        assertEquals(URL, screen.getLinkAt(3, -1));
        assertNull(screen.getLinkAt(4, -1));
        assertEquals(URL, screen.getLinkAt(0, 0));
        assertEquals(URL, screen.getLinkAt(1, 0));
        assertEquals(URL, screen.getLinkAt(2, 0));
        assertNull(screen.getLinkAt(0, 1));
        type(emulator, "\033[1;2H!");
        assertNull(screen.getLinkAt(0, 0));
        assertNull(screen.getLinkAt(1, 0));
        assertEquals(URL, screen.getLinkAt(2, 0));
        type(emulator, "\033[K");
        assertNull(screen.getLinkAt(2, 0));
        type(emulator, "\033[3J");
        assertNull(screen.getLinkAt(3, -1));
        assertNull(screen.getLinkAt(-1, 0));
    }

    @Test public void insertAndDeletePreserveOverlappingLinks() {
        TerminalEmulator emulator = new TerminalEmulator(new Output(), 8, 3, 8, 16, 128, null);
        TerminalBuffer screen = emulator.getScreen();
        type(emulator, "A" + OPEN + "B\033]8;;https://example.org/c\007C" + CLOSE + "D");
        type(emulator, "\033[1;2H\033[@");
        assertNull(screen.getLinkAt(1, 0));
        assertEquals(URL, screen.getLinkAt(2, 0));
        assertEquals("https://example.org/c", screen.getLinkAt(3, 0));
        type(emulator, "\033[P");
        assertEquals(URL, screen.getLinkAt(1, 0));
        assertEquals("https://example.org/c", screen.getLinkAt(2, 0));
        assertNull(screen.getLinkAt(3, 0));
    }

    @Test public void resizeReflowsAnchorsIncludingTrailingSpacesBeyondTheCursor() {
        TerminalEmulator emulator = new TerminalEmulator(new Output(), 6, 3, 8, 16, 128, null);
        type(emulator, "ab" + OPEN + "x y " + CLOSE + "\033[1;2H");
        emulator.resize(4, 3, 8, 16);
        TerminalBuffer screen = emulator.getScreen();
        assertNull(screen.getLinkAt(1, 0));
        assertEquals(URL, screen.getLinkAt(2, 0));
        assertEquals(URL, screen.getLinkAt(3, 0));
        assertEquals(URL, screen.getLinkAt(0, 1));
        assertEquals(URL, screen.getLinkAt(1, 1));
        assertNull(screen.getLinkAt(2, 1));
    }

    @Test public void onlyExplicitCompletedBrowserRequestsCallTheHost() {
        Output output = new Output();
        TerminalEmulator emulator = new TerminalEmulator(output, 20, 3, 8, 16, 128, null);
        type(emulator, OPEN + "click" + CLOSE + "\033]7777;other;ignore\007\033]7777;open;\007");
        assertTrue(output.opened.isEmpty());
        type(emulator, "\033]7777;open;" + URL + "\033");
        assertTrue(output.opened.isEmpty());
        type(emulator, "\\\033]7777;open;https://example.org/next\007");
        assertEquals(Arrays.asList(URL, "https://example.org/next"), output.opened);
        assertEquals("click", emulator.getScreen().getTranscriptText());
    }

    @Test public void oversizedControlStringsDiscardTheirEntirePayloadAndResumeAtTheTerminator() {
        Output output = new Output();
        TerminalEmulator emulator = new TerminalEmulator(output, 20, 3, 8, 16, 128, null);
        char[] longPayload = new char[8193];
        Arrays.fill(longPayload, 'a');
        type(emulator, "\033]7777;open;" + new String(longPayload));
        type(emulator, "private tail\007visible");
        type(emulator, "\033P" + new String(longPayload) + "private tail\033");
        type(emulator, "\\ text");
        assertTrue(output.opened.isEmpty());
        assertEquals("visible text", emulator.getScreen().getTranscriptText());
    }

    @Test public void recycledRowsDropLinksAndWrapAndInactiveHistoryStaysLazyOnResize() {
        TerminalBuffer buffer = new TerminalBuffer(4, 3, 2);
        buffer.setChar(0, 0, 'a', TextStyle.NORMAL, URL);
        buffer.setLineWrap(0);
        buffer.scrollDownOneLine(0, 2, TextStyle.NORMAL);
        assertEquals(URL, buffer.getLinkAt(0, -1));
        buffer.scrollDownOneLine(0, 2, TextStyle.NORMAL);
        assertNull(buffer.getLinkAt(0, 1));
        assertFalse(buffer.getLineWrap(1));
        buffer.resize(6, 2, 1024, new int[]{0, 0}, TextStyle.NORMAL, false);
        assertEquals(2 + buffer.getActiveTranscriptRows(), Arrays.stream(buffer.mLines).filter(row -> row != null).count());
    }

    private static final class Output extends TerminalOutput {
        final List<String> opened = new ArrayList<>();
        @Override public void write(byte[] data, int offset, int count) {}
        @Override public void titleChanged(String oldTitle, String newTitle) {}
        @Override public void onCopyTextToClipboard(String text) {}
        @Override public void onPasteTextFromClipboard() {}
        @Override public void onBell() {}
        @Override public void onColorsChanged() {}
        @Override public void onOpenUri(String uri) { opened.add(uri); }
    }
}
