package com.nullandkale.nullspace.model.computer;

import com.nullandkale.nullspace.ui.terminal.TerminalBuffer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The console's full-screen editor, driven by keys as a player types them, beside the line-by-line {@code edit} that stays. */
class NanoEditorTest
{
    @Test
    void unicodeEditingSearchingAndVerticalMovementPreserveWholeCharacters()
    {
        var c = computer();
        c.input("nano unicode.txt\rA\uD83D\uDE80B\r\u661FX\r");
        // Search from the empty third line wraps to the supplementary character.
        c.input("\027\uD83D\uDE80\r\033[3~\023");
        assertEquals("AB\n\u661FX\n\n", c.files.read("/home/crew/unicode.txt"), "Search accepts the character and Delete removes its entire pair");
        c.input("\uD83D\uDE80\033[C\177\023");
        assertEquals("A\uD83D\uDE80\n\u661FX\n\n", c.files.read("/home/crew/unicode.txt"), "Backspace after moving right removes B, not half of the preceding pair");
        c.input("\033[B\033[AQ\023");
        assertEquals("AQ\uD83D\uDE80\n\u661FX\n\n", c.files.read("/home/crew/unicode.txt"), "Vertical movement clamps the caret to a character boundary");
        assertDoesNotThrow(() -> ComputerImageCodec.encode(c.save()));
    }

    private static final String UP = "\033[A", DOWN = "\033[B", RIGHT = "\033[C", END = "\033[F", HOME = "\033[H", DELETE = "\033[3~";

    private static VirtualComputer computer()
    {
        return new VirtualComputer((n, a) -> 0);
    }

    private static boolean screenShows(VirtualComputer c, String text)
    {
        for (int row = 0; row < TerminalBuffer.ROWS; row++)
            if (c.display.row(row).contains(text))
                return true;
        return false;
    }

    @Test
    void nanoOpensAFileEditsItWithTheCursorKeysAndSavesWithCtrlO()
    {
        var c = computer();
        c.files.write("/home/crew/notes.txt", "first\nthird\n");
        c.input("nano notes.txt\r");
        assertTrue(screenShows(c, "nano  /home/crew/notes.txt"), "The title line names the file");
        assertTrue(screenShows(c, "^X") && screenShows(c, "Exit"), "Two lines of key help at the bottom");
        assertEquals(1, c.display.cursorRow(), "The cursor starts on the first line of text");
        // End of the first line, a new line, and the missing word.
        c.input(END + "\rsecond");
        c.input("\017");
        assertEquals("first\nsecond\nthird\n", c.files.read("/home/crew/notes.txt"));
        assertTrue(screenShows(c, "Wrote 3 lines"));
        c.input("\030");
        assertTrue(screenShows(c, "crew:/home/crew$"), "Ctrl-X with nothing unsaved returns to the prompt");
    }

    @Test
    void exitAsksToSaveChangesAndBackspaceAndDeleteJoinLines()
    {
        var c = computer();
        c.files.write("/home/crew/a.txt", "ab\ncd\n");
        c.input("nano a.txt\r");
        // Delete at the end of the first line joins the second to it; Backspace at the start of a line joins it to the one above.
        c.input(END + DELETE);
        c.input(HOME + RIGHT + RIGHT + "\rX" + HOME + "\177");
        c.input("\030");
        assertTrue(screenShows(c, "Save modified buffer?"), "Ctrl-X with changes asks first");
        c.input("n");
        assertEquals("ab\ncd\n", c.files.read("/home/crew/a.txt"), "No leaves the file as it was");
        c.input("nano a.txt\r" + DOWN + "\177\030y");
        assertEquals("abcd\n", c.files.read("/home/crew/a.txt"), "Yes saves before closing");
    }

    @Test
    void cutPasteAndSearch()
    {
        var c = computer();
        c.input("nano new.sh\r");
        c.input("one\rtwo\rthree");
        c.input(UP + UP + "\013");
        c.input(DOWN + "\025");
        c.input("\023");
        assertEquals("two\none\nthree\n", c.files.read("/home/crew/new.sh"), "Ctrl-K cuts the line and Ctrl-U pastes it above the cursor line");
        // From the top, the search finds "three" on the third line (screen row 3, under the title line).
        c.input(UP + UP + HOME + "\027thr\r");
        assertEquals(3, c.display.cursorRow(), "Ctrl-W finds the text and moves the cursor to it");
        c.input("\003");
        assertTrue(screenShows(c, "line 3/3"), "Ctrl-C shows the position");
        c.input("\030");
        assertTrue(screenShows(c, "crew:"), "Back at the prompt");
    }

    @Test
    void editStaysTheLineByLineEditor()
    {
        var c = computer();
        c.input("edit plain.txt\rhello\r.\r");
        assertEquals("hello\n", c.files.read("/home/crew/plain.txt"));
    }

    @Test
    void theEditorRespectsTheFileLimit()
    {
        var c = computer();
        c.input("nano big.txt\r");
        String chunk = "x".repeat(1023);
        for (int i = 0; i < 16; i++)
            c.input(chunk + "\r");
        c.input("overflow");
        c.input("\017\030");
        assertEquals((chunk + "\n").repeat(16), c.files.read("/home/crew/big.txt"), "The full file survives and additional input is refused");
    }
}
