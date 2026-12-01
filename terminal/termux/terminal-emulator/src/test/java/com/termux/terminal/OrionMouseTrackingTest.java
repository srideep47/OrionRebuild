package com.termux.terminal;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class OrionMouseTrackingTest {
    private final StringBuilder reports = new StringBuilder();
    private final TerminalEmulator terminal = new TerminalEmulator(new TerminalOutput() {
        @Override public void write(byte[] data, int offset, int count) {
            reports.append(new String(data, offset, count, StandardCharsets.US_ASCII));
        }
        @Override public void titleChanged(String oldTitle, String newTitle) {}
        @Override public void onCopyTextToClipboard(String text) {}
        @Override public void onPasteTextFromClipboard() {}
        @Override public void onBell() {}
        @Override public void onColorsChanged() {}
    }, 80, 24, 8, 16, 100, null);

    private void mode(String sequence) {
        byte[] data = sequence.getBytes(StandardCharsets.US_ASCII);
        terminal.append(data, data.length);
    }

    @Test public void allMotionReportsFingerClicksWheelAndUnpressedMouseMotion() {
        mode("\033[?1003h\033[?1006h");
        assertTrue(terminal.isMouseTrackingAllMotion());
        terminal.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON, 11, 6, true);
        terminal.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON, 11, 6, false);
        terminal.sendMouseEvent(TerminalEmulator.MOUSE_WHEELUP_BUTTON, 11, 6, true);
        terminal.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON_MOVED, 14, 9, true);
        terminal.sendMouseEvent(TerminalEmulator.MOUSE_NO_BUTTON_MOVED, 13, 7, true);
        assertEquals("\033[<0;11;6M\033[<0;11;6m\033[<64;11;6M\033[<32;14;9M\033[<35;13;7M", reports.toString());
    }

    @Test public void switchingModesLimitsReportsAndDisablingRestoresLocalTouch() {
        mode("\033[?1003h\033[?1006h\033[?1002h");
        assertFalse(terminal.isMouseTrackingAllMotion());
        terminal.sendMouseEvent(TerminalEmulator.MOUSE_NO_BUTTON_MOVED, 7, 5, true);
        terminal.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON_MOVED, 7, 5, true);
        mode("\033[?1000h");
        terminal.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON_MOVED, 7, 5, true);
        terminal.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON, 7, 5, true);
        mode("\033[?1000l");
        assertFalse(terminal.isMouseTrackingActive());
        terminal.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON, 7, 5, true);
        assertEquals("\033[<32;7;5M\033[<0;7;5M", reports.toString());
    }
}
