package com.nullandkale.nullspace.model.computer;

import com.nullandkale.nullspace.ui.terminal.TerminalBuffer;

import java.util.ArrayList;
import java.util.List;

/**
 * A small full-screen editor for the console, after nano (docs/design/planet-computers-and-rendering.md, computers): {@code nano file} opens it, beside
 * the line-by-line {@code edit}, which stays. The arrow keys, Home, End, Page Up and Page Down move; typing inserts; Enter splits a line; Backspace and
 * Delete join them. Ctrl-O (or Ctrl-S) saves, Ctrl-X exits (asking first when there are unsaved changes), Ctrl-K cuts the line, Ctrl-U pastes it,
 * Ctrl-W searches and Ctrl-C shows the position. A title line, the text, a message line and two lines of key help fill the 80 by 25 screen.
 */
public final class NanoEditor
{
    static final int COLUMNS = TerminalBuffer.COLUMNS, ROWS = TerminalBuffer.ROWS;

    /** Rows of text between the title line and the message line and the two help lines. */
    static final int TEXT_ROWS = ROWS - 4;

    /** Spaces a Tab inserts. */
    static final int TAB = 4;

    enum Mode
    {
        EDIT, EXIT, SEARCH
    }

    private final VirtualFiles files;
    final String path;
    final List<StringBuilder> lines = new ArrayList<>();
    int row, col;
    private int top, left;
    boolean modified;
    private String message = "", escape = "", lastSearch = "";
    private Mode mode = Mode.EDIT;
    private final StringBuilder prompt = new StringBuilder();
    private final List<String> cut = new ArrayList<>();
    private boolean cutting;

    public NanoEditor(VirtualFiles files, String path, String text)
    {
        this.files = files;
        this.path = path;
        for (var line : text.split("\n", -1))
            lines.add(new StringBuilder(line));
        // A file ends with a newline; the empty line after it is not a line of the file.
        if (lines.size() > 1 && lines.getLast().isEmpty() && text.endsWith("\n"))
            lines.removeLast();
        message = lines.size() + " lines read";
    }

    /** The text as saved: the lines joined, ending with a newline. */
    public String text()
    {
        var out = new StringBuilder();
        for (var line : lines)
            out.append(line).append('\n');
        return out.toString();
    }

    int size()
    {
        int total = 0;
        for (var line : lines)
            total += line.length() + 1;
        return total;
    }

    /** Handles typed input; returns true once the editor has closed. */
    public boolean input(String input)
    {
        for (int i = 0; i < input.length(); i++)
        {
            int c = input.codePointAt(i);
            i += Character.charCount(c) - 1;
            if (!escape.isEmpty())
            {
                escape += Character.toString(c);
                if (escape.equals("\033[") || escape.equals("\033O"))
                    continue;
                if (escape.length() > 8 || c >= '@' && c <= '~')
                {
                    String sequence = escape;
                    escape = "";
                    if (mode == Mode.EDIT)
                        key(sequence);
                }
                continue;
            }
            if (c == 27)
            {
                escape = "\033";
                continue;
            }
            if (mode == Mode.EXIT)
            {
                int answer = Character.toLowerCase(c);
                if (answer == 'y')
                {
                    if (save())
                        return true;
                    mode = Mode.EDIT;
                }
                else if (answer == 'n')
                    return true;
                else if (answer == 'c' || c == 3 || c == 24)
                {
                    mode = Mode.EDIT;
                    message = "Cancelled";
                }
                continue;
            }
            if (mode == Mode.SEARCH)
            {
                if (c == '\r' || c == '\n')
                {
                    if (!prompt.isEmpty())
                        lastSearch = prompt.toString();
                    mode = Mode.EDIT;
                    search(lastSearch);
                }
                else if (c == 3 || c == 23)
                {
                    mode = Mode.EDIT;
                    message = "Cancelled";
                }
                else if ((c == 127 || c == 8) && !prompt.isEmpty())
                    prompt.setLength(Character.offsetByCodePoints(prompt, prompt.length(), -1));
                else if (c >= 32 && !Character.isISOControl(c) && (c < Character.MIN_SURROGATE || c > Character.MAX_SURROGATE) && prompt.length() + Character.charCount(c) <= 60)
                    prompt.appendCodePoint(c);
                continue;
            }
            if (!edit(c))
                return true;
        }
        return false;
    }

    /** One typed character in the text; returns false when it closes the editor. */
    private boolean edit(int c)
    {
        boolean wasCutting = cutting;
        cutting = false;
        // A message lasts until the next key, as in nano.
        message = "";
        switch (c)
        {
            case 15, 19 -> save();
            case 24 ->
            {
                if (!modified)
                    return false;
                mode = Mode.EXIT;
            }
            case 11 ->
            {
                if (!wasCutting)
                    cut.clear();
                cut.add(lines.get(row).toString());
                if (lines.size() > 1)
                    lines.remove(row);
                else
                    lines.getFirst().setLength(0);
                row = Math.min(row, lines.size() - 1);
                col = 0;
                modified = true;
                cutting = true;
                message = "Cut " + cut.size() + (cut.size() == 1 ? " line" : " lines");
            }
            case 21 ->
            {
                if (cut.isEmpty())
                    message = "Nothing to paste";
                else if (size() + cut.stream().mapToInt(l -> l.length() + 1).sum() > VirtualFiles.MAX_FILE)
                    message = "File limit reached";
                else
                {
                    for (var line : cut)
                        lines.add(row++, new StringBuilder(line));
                    col = 0;
                    modified = true;
                    message = "Pasted " + cut.size() + (cut.size() == 1 ? " line" : " lines");
                }
            }
            case 23 ->
            {
                mode = Mode.SEARCH;
                prompt.setLength(0);
            }
            case 3 -> message = "line " + (row + 1) + "/" + lines.size() + ", col " + (col + 1) + "/" + (lines.get(row).length() + 1);
            case '\r', '\n' ->
            {
                if (size() + 1 > VirtualFiles.MAX_FILE)
                    message = "File limit reached";
                else
                {
                    var line = lines.get(row);
                    var rest = new StringBuilder(line.substring(col));
                    line.setLength(col);
                    lines.add(++row, rest);
                    col = 0;
                    modified = true;
                }
            }
            case 127, 8 ->
            {
                if (col > 0)
                {
                    int previous = Character.offsetByCodePoints(lines.get(row), col, -1);
                    lines.get(row).delete(previous, col);
                    col = previous;
                    modified = true;
                }
                else if (row > 0)
                {
                    var line = lines.remove(row--);
                    col = lines.get(row).length();
                    lines.get(row).append(line);
                    modified = true;
                }
            }
            case '\t' -> insert(" ".repeat(TAB));
            default ->
            {
                if (c >= 32 && !Character.isISOControl(c) && (c < Character.MIN_SURROGATE || c > Character.MAX_SURROGATE))
                    insert(Character.toString(c));
            }
        }
        return true;
    }

    private void insert(String text)
    {
        if (size() + text.length() > VirtualFiles.MAX_FILE || lines.get(row).length() + text.length() > 1024)
        {
            message = "File limit reached";
            return;
        }
        lines.get(row).insert(col, text);
        col += text.length();
        modified = true;
    }

    /** A cursor key or Delete. */
    private void key(String sequence)
    {
        cutting = false;
        message = "";
        switch (sequence)
        {
            case "\033[A", "\033OA" -> row = Math.max(0, row - 1);
            case "\033[B", "\033OB" -> row = Math.min(lines.size() - 1, row + 1);
            case "\033[C", "\033OC" ->
            {
                if (col < lines.get(row).length())
                    col = Character.offsetByCodePoints(lines.get(row), col, 1);
                else if (row < lines.size() - 1)
                {
                    row++;
                    col = 0;
                }
            }
            case "\033[D", "\033OD" ->
            {
                if (col > 0)
                    col = Character.offsetByCodePoints(lines.get(row), col, -1);
                else if (row > 0)
                    col = lines.get(--row).length();
            }
            case "\033[H", "\033[1~", "\033OH" -> col = 0;
            case "\033[F", "\033[4~", "\033OF" -> col = lines.get(row).length();
            case "\033[5~" -> row = Math.max(0, row - TEXT_ROWS);
            case "\033[6~" -> row = Math.min(lines.size() - 1, row + TEXT_ROWS);
            case "\033[3~" ->
            {
                var line = lines.get(row);
                if (col < line.length())
                {
                    line.delete(col, Character.offsetByCodePoints(line, col, 1));
                    modified = true;
                }
                else if (row < lines.size() - 1)
                {
                    line.append(lines.remove(row + 1));
                    modified = true;
                }
            }
            default ->
                {
                }
        }
        col = Math.min(col, lines.get(row).length());
        if (col > 0 && col < lines.get(row).length() && Character.isLowSurrogate(lines.get(row).charAt(col)) && Character.isHighSurrogate(lines.get(row).charAt(col - 1)))
            col--;
    }

    /** Finds the text after the cursor, wrapping to the top. */
    private void search(String text)
    {
        if (text.isEmpty())
        {
            message = "Cancelled";
            return;
        }
        int start = row;
        for (int n = 0; n <= lines.size(); n++)
        {
            int r = (start + n) % lines.size();
            int from = n == 0 ? col + 1 : 0;
            int at = from <= lines.get(r).length() ? lines.get(r).indexOf(text, from) : -1;
            if (at >= 0)
            {
                row = r;
                col = at;
                message = start + n >= lines.size() ? "Search wrapped" : "";
                return;
            }
        }
        message = "\"" + text + "\" not found";
    }

    /** Saves the file; false (with the reason shown) when the disk refuses it. */
    boolean save()
    {
        try
        {
            files.write(path, text());
            modified = false;
            message = "Wrote " + lines.size() + (lines.size() == 1 ? " line" : " lines");
            return true;
        }
        catch (IllegalArgumentException e)
        {
            message = "Not saved: " + e.getMessage();
            return false;
        }
    }

    private static String pad(String text)
    {
        return text.length() >= COLUMNS ? text.substring(0, COLUMNS) : text + " ".repeat(COLUMNS - text.length());
    }

    /** The whole screen, drawn with the console's escape sequences, and the cursor left where typing goes. */
    public String render()
    {
        if (row < top)
            top = row;
        if (row >= top + TEXT_ROWS)
            top = row - TEXT_ROWS + 1;
        if (col < left)
            left = col;
        if (col >= left + COLUMNS - 1)
            left = col - COLUMNS + 2;
        var out = new StringBuilder("\033[0m\033[2J\033[H");
        String title = "  nano  " + path + (modified ? "  (modified)" : "");
        out.append("\033[7m").append(pad(title)).append("\033[0m");
        for (int r = 0; r < TEXT_ROWS; r++)
        {
            out.append("\033[").append(r + 2).append(";1H");
            int index = top + r;
            if (index < lines.size())
            {
                var line = lines.get(index);
                if (left < line.length())
                    out.append(line, left, Math.min(line.length(), left + COLUMNS));
            }
        }
        out.append("\033[").append(ROWS - 2).append(";1H");
        if (mode == Mode.EXIT)
            out.append("\033[7m").append(pad("Save modified buffer?  Y Yes   N No   C Cancel")).append("\033[0m");
        else if (mode == Mode.SEARCH)
            out.append("\033[7m").append(pad("Search" + (lastSearch.isEmpty() ? "" : " [" + lastSearch + "]") + ": " + prompt)).append("\033[0m");
        else if (!message.isEmpty())
            out.append(pad("[ " + message + " ]"));
        help(out, ROWS - 1, new String[][]{{"^O", "Save"}, {"^W", "Where Is"}, {"^K", "Cut"}, {"^C", "Position"}});
        help(out, ROWS, new String[][]{{"^X", "Exit"}, {"^S", "Save"}, {"^U", "Paste"}, {"Home/End", "Line"}});
        if (mode == Mode.EDIT)
            out.append("\033[").append(row - top + 2).append(';').append(col - left + 1).append('H');
        else
            out.append("\033[").append(ROWS - 2).append(';').append(Math.min(COLUMNS, (mode == Mode.SEARCH ? 9 + (lastSearch.isEmpty() ? 0 : lastSearch.length() + 3) + prompt.length() : 48))).append('H');
        return out.toString();
    }

    private static void help(StringBuilder out, int screenRow, String[][] keys)
    {
        out.append("\033[").append(screenRow).append(";1H");
        int width = 0;
        for (var key : keys)
        {
            out.append("\033[7m").append(key[0]).append("\033[0m ").append(key[1]);
            int used = key[0].length() + 1 + key[1].length();
            int gap = Math.max(1, COLUMNS / keys.length - used);
            if (width + used + gap < COLUMNS)
                out.append(" ".repeat(gap));
            width += used + gap;
        }
    }
}
