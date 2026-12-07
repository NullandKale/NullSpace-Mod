package com.nullandkale.nullspace.render.effects;

import com.nullandkale.nullspace.gameplay.systems.AirView;
import com.nullandkale.nullspace.ui.screen.SceneScreen;

import java.util.ArrayList;
import java.util.List;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

import com.mojang.blaze3d.platform.InputConstants;

/**
 * The air view (docs/design/ship-systems-and-viewports.md, seeing the air): toggled with a key (J by default), it draws the air of the vessel the player
 * stands in as grey fog, cell by cell, from the field the server sends twice a second ({@link AirView}). Each level of air from thin to full is a shade
 * from dark grey to white, about a third opaque at full air, drawn just inside the cells as the faces where the level changes or meets a wall, so a full room is
 * an even haze and an emptier one a darker, fainter haze. A room's air is the same throughout, so the fog cannot show where it goes: each face air leaks
 * through is marked in red over the fog. Each machine that draws power gets a thin shell just outside its block: green while it has all it draws, amber
 * while its kind is short of power, red while it is switched off or at level 0. The faces are depth-tested like any world gizmo, so walls in front hide
 * the fog behind them.
 */
public final class AirViewRenderer
{
    public static final KeyMapping KEY = new KeyMapping("key.nullspace.air_view", InputConstants.Type.KEYBOARD, InputConstants.KEY_J, KeyMapping.Category.register(Identifier.parse("nullspace:nullspace")));

    record Face(Vec3 from, Vec3 to, Direction normal, int argb)
    {}

    private static boolean on;
    private static List<Face> faces = List.of();
    private static String dimension = "";

    public static boolean on()
    {
        return on;
    }

    /** Whether the air view has a field from the server to draw: it is on and the server's first field since has come. */
    public static boolean drawing()
    {
        return on && !faces.isEmpty();
    }

    /** Switches the air view on or off, as the key does. */
    public static void set(boolean value)
    {
        if (on == value || !ClientPlayNetworking.canSend(AirView.Toggle.TYPE))
            return;
        on = value;
        faces = List.of();
        ClientPlayNetworking.send(new AirView.Toggle(on));
    }

    public static void initialize()
    {
        KeyMappingHelper.registerKeyMapping(KEY);
        ClientTickEvents.END_CLIENT_TICK.register(client ->
        {
            while (KEY.consumeClick())
            {
                if (client.player == null || !ClientPlayNetworking.canSend(AirView.Toggle.TYPE))
                    continue;
                on = !on;
                faces = List.of();
                ClientPlayNetworking.send(new AirView.Toggle(on));
                client.player.sendOverlayMessage(Component.literal(on ? "Air view on" : "Air view off"));
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(AirView.Field.TYPE, (packet, context) -> context.client().execute(() -> accept(packet)));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() ->
        {
            on = false;
            faces = List.of();
        }));
    }

    /** A leak's mark: red, and plainer than the fog so it is seen through it. */
    static final int LEAK = 0xb0ff3020;

    /** A machine's shell by its power: powered, short, off. */
    static final int[] POWER = {0x7040e060, 0x90f0b020, 0x90ff3020};

    /** How far a machine's shell sits outside its block, so the block's own faces do not hide it. */
    static final double SHELL = -.03;

    /** How far a leak's mark sits inside its cell, in front of the fog face on the same side. */
    static final double LEAK_INSET = .04;

    /** The shade of a level of air: dark grey and faint when thin, white when full. */
    static int color(int level)
    {
        int grey = 110 + 145 * level / 15, alpha = 16 + 5 * level;
        return alpha << 24 | grey << 16 | grey << 8 | grey;
    }

    static void accept(AirView.Field field)
    {
        var mc = Minecraft.getInstance();
        if (!on || mc.level == null)
            return;
        dimension = mc.level.dimension().identifier().toString();
        var out = new ArrayList<Face>();
        var origin = field.origin();
        for (int y = 0; y < field.sy(); y++)
            for (int z = 0; z < field.sz(); z++)
                for (int x = 0; x < field.sx(); x++)
                {
                    int level = level(field, x, y, z);
                    if (level == 0)
                        continue;
                    var p = origin.offset(x, y, z);
                    for (var side : Direction.values())
                    {
                        if (level(field, x + side.getStepX(), y + side.getStepY(), z + side.getStepZ()) == level)
                            continue;
                        out.add(face(p, side, color(level)));
                    }
                }
        for (int i = 0; i < field.leaks().length; i++)
            out.add(face(BlockPos.of(field.leaks()[i]), Direction.values()[field.sides()[i]], LEAK, LEAK_INSET));
        for (int i = 0; i < field.machines().length; i++)
            for (var side : Direction.values())
                out.add(face(BlockPos.of(field.machines()[i]), side, POWER[field.power()[i]], SHELL));
        faces = List.copyOf(out);
    }

    /** A cell's level, 0 outside the window or inside a solid block (fog never fills a wall). */
    static int level(AirView.Field field, int x, int y, int z)
    {
        if (x < 0 || y < 0 || z < 0 || x >= field.sx() || y >= field.sy() || z >= field.sz())
            return 0;
        var mc = Minecraft.getInstance();
        var p = field.origin().offset(x, y, z);
        if (mc.level != null && mc.level.getBlockState(p).isCollisionShapeFullBlock(mc.level, p))
            return 0;
        return field.level(x, y, z);
    }

    /** How far a face sits inside its cell, so one against a wall is not in the wall's own plane (where the depth test would hide it). */
    static final double INSET = .02;

    static Face face(BlockPos p, Direction side, int argb)
    {
        return face(p, side, argb, INSET);
    }

    static Face face(BlockPos p, Direction side, int argb, double e)
    {
        double x = p.getX(), y = p.getY(), z = p.getZ();
        return switch (side)
        {
            case DOWN -> new Face(new Vec3(x, y + e, z), new Vec3(x + 1, y + e, z + 1), side, argb);
            case UP -> new Face(new Vec3(x, y + 1 - e, z), new Vec3(x + 1, y + 1 - e, z + 1), side, argb);
            case NORTH -> new Face(new Vec3(x, y, z + e), new Vec3(x + 1, y + 1, z + e), side, argb);
            case SOUTH -> new Face(new Vec3(x, y, z + 1 - e), new Vec3(x + 1, y + 1, z + 1 - e), side, argb);
            case WEST -> new Face(new Vec3(x + e, y, z), new Vec3(x + e, y + 1, z + 1), side, argb);
            case EAST -> new Face(new Vec3(x + 1 - e, y, z), new Vec3(x + 1 - e, y + 1, z + 1), side, argb);
        };
    }

    /** Draws the current field's faces; called once a frame with the other world gizmos. */
    public static void draw(LevelRenderer renderer)
    {
        var mc = Minecraft.getInstance();
        if (!on || faces.isEmpty() || mc.level == null || mc.gui.screen() instanceof SceneScreen || !dimension.equals(mc.level.dimension().identifier().toString()))
            return;
        try (var collector = renderer.collectPerFrameRenderThreadGizmos())
        {
            for (var face : faces)
                Gizmos.rect(face.from(), face.to(), face.normal(), GizmoStyle.fill(face.argb()));
        }
    }

    private AirViewRenderer()
    {
    }
}
