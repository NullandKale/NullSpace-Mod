package com.nullandkale.nullspace.core;

import java.util.*;
import java.util.function.*;

import net.minecraft.server.MinecraftServer;

/**
 * The state one server holds, and the phases its systems tick in; no cross-server singleton state. Systems and their lifetime are
 * {@link com.nullandkale.nullspace.core.systems.ServerSystems} (docs/design/lifecycle.md).
 */
public final class ServerContext
{
    public static final class Key<T>
    {
    }

    public enum Phase
    {
        SESSIONS, COMPUTERS, TRAVEL, SYSTEMS, SCENES, TERRAIN, COMBAT, NAVIGATION, SURVIVAL, FIXTURES, SAVE
    }

    private static final Map<MinecraftServer, ServerContext> ACTIVE = new IdentityHashMap<>();
    private final Map<Key<?>, Object> services = new IdentityHashMap<>();

    public static ServerContext get(MinecraftServer server)
    {
        return ACTIVE.computeIfAbsent(server, s -> new ServerContext());
    }

    public static boolean isActive(MinecraftServer server)
    {
        return ACTIVE.containsKey(server);
    }

    @SuppressWarnings("unchecked")
    public <T> T service(Key<T> key, Supplier<T> factory)
    {
        return (T) services.computeIfAbsent(key, k -> factory.get());
    }

    @SuppressWarnings("unchecked")
    public <T> T existing(Key<T> key)
    {
        return (T) services.get(key);
    }

    @SuppressWarnings("unchecked")
    public <T> T remove(Key<T> key)
    {
        return (T) services.remove(key);
    }

    public <T> void put(Key<T> key, T value)
    {
        services.put(key, value);
    }

    /** Forgets a server once it has stopped (called by {@link com.nullandkale.nullspace.core.systems.ServerSystems}, after every system has stopped). */
    public static void drop(MinecraftServer server)
    {
        ACTIVE.remove(server);
    }

    private ServerContext()
    {
    }
}
