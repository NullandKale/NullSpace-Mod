package com.nullandkale.nullspace.model.computer;

import java.util.ArrayList;
import java.util.List;

/** UTF-16 packet budgets must never split a supplementary character between UTF-8 encodings. */
public final class KeyboardPackets
{
    public static final int MAX_LENGTH = 256;

    public static List<String> split(String text)
    {
        var packets = new ArrayList<String>();
        for (int at = 0; at < text.length();)
        {
            int end = Math.min(text.length(), at + MAX_LENGTH);
            if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1)) && Character.isLowSurrogate(text.charAt(end)))
                end--;
            packets.add(text.substring(at, end));
            at = end;
        }
        return List.copyOf(packets);
    }

    private KeyboardPackets()
    {
    }
}
