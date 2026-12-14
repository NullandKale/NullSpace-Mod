package com.nullandkale.nullspace.model.computer;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KeyboardPacketsTest
{
    @Test
    void supplementaryCharactersSurviveEveryPacketBoundaryAndUtf8Encoding()
    {
        for (int prefix = 0; prefix < 1024; prefix++)
        {
            String text = "a".repeat(prefix) + "\uD83D\uDE80".repeat(300) + "tail";
            var decoded = new StringBuilder();
            for (String packet : KeyboardPackets.split(text))
            {
                assertFalse(packet.isEmpty());
                assertTrue(packet.length() <= KeyboardPackets.MAX_LENGTH);
                decoded.append(new String(packet.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
            }
            assertEquals(text, decoded.toString(), "UTF-16 offset " + prefix);
        }
        assertTrue(KeyboardPackets.split("").isEmpty());
        assertEquals(List.of("x".repeat(256), "x"), KeyboardPackets.split("x".repeat(257)));
    }
}
