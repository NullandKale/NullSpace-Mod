package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.gameplay.sound.ShipAmbience;

import net.minecraft.world.phys.Vec3;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The game never brightens a sound (the live session of November 27): a cue plays as it was made, and what the game changes as it plays only makes it louder,
 * quieter or deeper. A stronger breach is louder and deeper, not a higher hiss; faster engines are louder, not brighter; the ship's hum is its own.
 */
class SoundBrightnessTest
{
    @Test
    void theGameOnlyEverDarkensASound()
    {
        float last = 1;
        for (int amount = 0; amount <= 2000; amount += 5)
        {
            float brightness = AirSounds.breachBrightness(amount);
            assertTrue(brightness <= 0, "A breach of " + amount + " is never brighter than its cue: " + brightness);
            assertTrue(brightness <= last, "A stronger breach is never brighter than a weaker one: " + amount);
            last = brightness;
        }
        assertTrue(AirSounds.breachVolume(150) > AirSounds.breachVolume(10), "A stronger breach is louder");
        assertTrue(AirSounds.refillBrightness(50) <= 0 && AirSounds.refillBrightness(90) <= 0, "A filling room is never brightened");
        for (double thrust = 0; thrust <= 1; thrust += .25)
            for (double speed = 0; speed <= 1; speed += .25)
                assertTrue(EngineSounds.hum(Vec3.ZERO, thrust, speed).brightness() <= 0, "The engines are never brightened at thrust " + thrust + " and speed " + speed);
        assertTrue(EngineSounds.hum(Vec3.ZERO, 1, 1).volume() > EngineSounds.hum(Vec3.ZERO, 1, 0).volume(), "Speed makes the engines louder instead");
        assertTrue(ShipAmbience.BRIGHTNESS <= 0, "The hum and the fuel chime play as made");
    }
}
