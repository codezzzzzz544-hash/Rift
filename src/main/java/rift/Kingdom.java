package rift;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/** Leaders choose a side. The side's capital is built the first time it is chosen. */
final class Kingdom {
    private record Theme(Block floor, Block road, Block wall, Block trim, Block pillar, Block roof,
                         Block light, Block glass, Block carpet, Block throne) {}

    private static final Theme NETHER = new Theme(Blocks.BLACKSTONE, Blocks.POLISHED_BLACKSTONE_BRICKS,
        Blocks.NETHER_BRICKS, Blocks.RED_NETHER_BRICKS, Blocks.POLISHED_BASALT, Blocks.CRIMSON_PLANKS,
        Blocks.SHROOMLIGHT, Blocks.RED_STAINED_GLASS, Blocks.RED_CARPET, Blocks.GOLD_BLOCK);

    private static final Theme VOID = new Theme(Blocks.DEEPSLATE_TILES, Blocks.POLISHED_DEEPSLATE,
        Blocks.DEEPSLATE_BRICKS, Blocks.OBSIDIAN, Blocks.BLACK_CONCRETE, Blocks.DARK_OAK_PLANKS,
        Blocks.SEA_LANTERN, Blocks.PURPLE_STAINED_GLASS, Blocks.PURPLE_CARPET, Blocks.CRYING_OBSIDIAN);

    static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) ->
            dispatcher.register(Commands.literal("side")
                .then(Commands.literal("nether").executes(c -> choose(c.getSource().getPlayerOrException(), "nether")))
                .then(Commands.literal("null").executes(c -> choose(c.getSource().getPlayerOrException(), "null")))));

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            // keep team and other Rift tags through death
            for (String tag : oldPlayer.getTags()) if (tag.startsWith("rift_")) newPlayer.addTag(tag);
            String side = Rift.get("side." + newPlayer.getUUID());
            if (!alive && side != null && !newPlayer.getTags().contains(Rift.OUT)) send(newPlayer, side);
        });
    }

    private static final Map<UUID, Long> HORN = new HashMap<>();

    static void recall(ServerPlayer p, String side) {
        if (p.getTags().contains(Rift.OUT) || p.getLastHurtByMob() != null) say(p, "You can't recall right now.");
        else send(p, side);
    }

    static void rally(ServerPlayer leader, String side) {
        if (leader.getTags().contains(Rift.OUT)) return;
        long now = System.currentTimeMillis();
        if (now - HORN.getOrDefault(leader.getUUID(), 0L) < 60000) {
            say(leader, "The horn needs a minute to rest.");
            return;
        }
        HORN.put(leader.getUUID(), now);
        for (ServerPlayer p : List.copyOf(leader.level().getServer().getPlayerList().getPlayers())) {
            if (p == leader || p.getTags().contains(Rift.OUT) || !side.equals(Wars.team(p))) continue;
            p.teleportTo(leader.level(), leader.getX(), leader.getY(), leader.getZ(), Set.of(), p.getYRot(), p.getXRot(), true);
            say(p, "Your leader calls you to battle!");
        }
        say(leader, "The war horn sounds.");
    }

    static int choose(ServerPlayer p, String side) {
        if (p.getTags().contains(Rift.OUT)) return say(p, "You're out until someone revives you.");
        String mine = Rift.get("side." + p.getUUID());
        if (mine != null && !mine.equals(side)) return say(p, "You already lead the " + mine + " side.");
        String leader = Rift.get("leader." + side);
        if (leader != null && !leader.equals(p.getUUID().toString())) return say(p, "That side already has a leader.");

        if (Rift.get("capital." + side) == null) {
            say(p, "Building your capital. The game may freeze for a moment.");
            boolean nether = side.equals("nether");
            ServerLevel level = p.level().getServer().getLevel(nether ? Level.NETHER : Level.OVERWORLD);
            int x = nether ? 0 : 1000, z = nether ? 0 : 1000;
            level.getChunk(x >> 4, z >> 4);
            int y = nether ? 64 : Math.max(64, Math.min(200, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z)));
            build(level, new BlockPos(x, y, z), nether ? NETHER : VOID, nether);
            Rift.set("capital." + side, x + ";" + y + ";" + z);
        }
        Rift.set("leader." + side, p.getUUID().toString());
        Rift.set("side." + p.getUUID(), side);
        for (String tag : java.util.List.copyOf(p.getTags())) if (tag.startsWith("rift_team_")) p.removeTag(tag);
        p.addTag("rift_team_" + side);
        send(p, side);
        return say(p, side.equals("nether") ? "Welcome, ruler of the Nether." : "Welcome, leader of the Null.");
    }

    private static void send(ServerPlayer p, String side) {
        String[] at = Rift.get("capital." + side).split(";");
        ServerLevel level = p.level().getServer().getLevel(side.equals("nether") ? Level.NETHER : Level.OVERWORLD);
        // just in front of the throne, facing it
        p.teleportTo(level, Integer.parseInt(at[0]) + 0.5, Integer.parseInt(at[1]),
            Integer.parseInt(at[2]) - 3.5, Set.of(), 180, 0, true);
    }

    private static int say(ServerPlayer p, String text) {
        p.sendSystemMessage(Component.literal(text));
        return 1;
    }

    /** Fills a box; coordinates are relative to the centre, and y = 0 is standing height. */
    private static void fill(ServerLevel level, BlockPos o, int x1, int y1, int z1, int x2, int y2, int z2, Block block) {
        for (BlockPos pos : BlockPos.betweenClosed(o.offset(x1, y1, z1), o.offset(x2, y2, z2))) {
            level.setBlock(pos, block.defaultBlockState(), 2);
        }
    }

    private static void build(ServerLevel level, BlockPos o, Theme t, boolean nether) {
        Block air = Blocks.AIR;
        // ground and clear space
        fill(level, o, -42, -4, -42, 42, -2, 42, t.floor());
        fill(level, o, -42, -1, -42, 42, -1, 42, t.floor());
        fill(level, o, -42, 0, -42, 42, 30, 42, air);
        // main roads
        fill(level, o, -2, -1, -34, 2, -1, 42, t.road());
        fill(level, o, -34, -1, -2, 34, -1, 2, t.road());
        // moat
        Block moat = nether ? Blocks.LAVA : Blocks.WATER;
        for (int s : new int[] {-1, 1}) {
            fill(level, o, -40, -2, s * 39, 40, -1, s * 40, moat);
            fill(level, o, s * 39, -2, -40, s * 40, -1, 40, moat);
        }
        fill(level, o, -3, -1, 38, 3, -1, 41, t.road());

        // curtain wall with battlements
        for (int s : new int[] {-1, 1}) {
            fill(level, o, -36, 0, s * 36, 36, 8, s * 36, t.wall());
            fill(level, o, s * 36, 0, -36, s * 36, 8, 36, t.wall());
            fill(level, o, -36, 5, s * 36, 36, 5, s * 36, t.trim());
            fill(level, o, s * 36, 5, -36, s * 36, 5, 36, t.trim());
            for (int i = -36; i <= 36; i += 2) {
                fill(level, o, i, 9, s * 36, i, 9, s * 36, t.wall());
                fill(level, o, s * 36, 9, i, s * 36, 9, i, t.wall());
            }
        }
        // corner towers
        for (int sx : new int[] {-36, 36}) {
            for (int sz : new int[] {-36, 36}) {
                fill(level, o, sx - 3, 0, sz - 3, sx + 3, 15, sz + 3, t.wall());
                fill(level, o, sx - 2, 0, sz - 2, sx + 2, 14, sz + 2, air);
                fill(level, o, sx - 4, 16, sz - 4, sx + 4, 16, sz + 4, t.trim());
                fill(level, o, sx - 2, 17, sz - 2, sx + 2, 17, sz + 2, t.roof());
                fill(level, o, sx - 1, 18, sz - 1, sx + 1, 19, sz + 1, t.roof());
                fill(level, o, sx, 20, sz, sx, 22, sz, t.pillar());
                fill(level, o, sx, 23, sz, sx, 23, sz, t.light());
                // doorway facing the centre
                fill(level, o, sx - Integer.signum(sx) * 3, 0, sz, sx - Integer.signum(sx) * 3, 2, sz, air);
                fill(level, o, sx, -1, sz, sx, -1, sz, t.light());
            }
        }
        // gatehouse on the south side
        fill(level, o, -7, 0, 34, 7, 12, 38, t.wall());
        fill(level, o, -3, 0, 34, 3, 6, 38, air);
        fill(level, o, -7, 13, 34, 7, 13, 38, t.trim());
        for (int x : new int[] {-5, 5}) fill(level, o, x, 8, 38, x, 10, 38, t.glass());

        // street lamps
        for (int d = 14; d <= 30; d += 8) {
            for (int s : new int[] {-1, 1}) {
                lamp(level, o, 3 * s, d, t);
                lamp(level, o, 3 * s, -d, t);
                lamp(level, o, d, 3 * s, t);
                lamp(level, o, -d, 3 * s, t);
            }
        }

        // the keep
        fill(level, o, -10, 0, -12, 10, 13, 8, t.wall());
        fill(level, o, -9, 0, -11, 9, 12, 7, air);
        fill(level, o, -10, 14, -12, 10, 14, 8, t.trim());
        fill(level, o, -7, 15, -9, 7, 16, 5, t.roof());
        fill(level, o, -4, 17, -6, 4, 18, 2, t.roof());
        fill(level, o, 0, 19, -2, 0, 24, -2, t.pillar());
        fill(level, o, 0, 25, -2, 0, 25, -2, t.light());
        fill(level, o, -2, 0, 8, 2, 5, 8, air);
        for (int z = -8; z <= 4; z += 4) {
            for (int s : new int[] {-1, 1}) {
                fill(level, o, 6 * s, 0, z, 6 * s, 12, z, t.pillar());
                fill(level, o, 6 * s, 4, z, 5 * s, 4, z, t.light());
                fill(level, o, 10 * s, 3, z, 10 * s, 9, z + 1, t.glass());
            }
        }
        for (int x = -7; x <= 7; x += 7) fill(level, o, x, 13, -2, x, 13, -2, t.light());
        fill(level, o, -1, 0, -5, 1, 0, 7, t.carpet());
        fill(level, o, -3, 0, -11, 3, 0, -8, t.trim());
        fill(level, o, -1, 1, -10, 1, 1, -10, t.throne());
        fill(level, o, -1, 1, -11, 1, 5, -11, t.throne());
        for (int s : new int[] {-1, 1}) {
            fill(level, o, 2 * s, 1, -10, 2 * s, 2, -10, t.pillar());
            fill(level, o, 2 * s, 3, -10, 2 * s, 3, -10, t.light());
            fill(level, o, 9 * s, 0, -11, 9 * s, 2, -8, Blocks.BOOKSHELF);
            fill(level, o, 9 * s, 0, 6, 9 * s, 0, 7, Blocks.CHEST);
        }
        fill(level, o, -8, 0, -3, -8, 0, -3, Blocks.ENCHANTING_TABLE);
        fill(level, o, 8, 0, -3, 8, 0, -3, Blocks.ANVIL);

        // houses
        for (int sx : new int[] {-1, 1}) {
            for (int sz : new int[] {-1, 1}) {
                house(level, o, 22 * sx, 12 * sz, t);
                house(level, o, 12 * sx, 22 * sz, t);
            }
        }
        // market stalls
        for (int sx : new int[] {-27, 27}) {
            for (int sz : new int[] {-27, 27}) {
                for (int dx : new int[] {-3, 3}) {
                    for (int dz : new int[] {-3, 3}) fill(level, o, sx + dx, 0, sz + dz, sx + dx, 3, sz + dz, t.pillar());
                }
                fill(level, o, sx - 3, 4, sz - 3, sx + 3, 4, sz + 3, t.roof());
                fill(level, o, sx - 2, 0, sz, sx + 2, 0, sz, Blocks.BARREL);
                fill(level, o, sx, 3, sz, sx, 3, sz, t.light());
            }
        }
    }

    private static void lamp(ServerLevel level, BlockPos o, int x, int z, Theme t) {
        fill(level, o, x, 0, z, x, 2, z, t.pillar());
        fill(level, o, x, 3, z, x, 3, z, t.light());
    }

    private static void house(ServerLevel level, BlockPos o, int x, int z, Theme t) {
        fill(level, o, x - 3, 0, z - 3, x + 3, 4, z + 3, t.wall());
        fill(level, o, x - 2, 0, z - 2, x + 2, 4, z + 2, Blocks.AIR);
        for (int dx : new int[] {-3, 3}) {
            for (int dz : new int[] {-3, 3}) fill(level, o, x + dx, 0, z + dz, x + dx, 4, z + dz, t.pillar());
            fill(level, o, x + dx, 1, z - 1, x + dx, 2, z + 1, t.glass());
        }
        // door on the side nearest the centre
        int door = z - Integer.signum(z) * 3;
        fill(level, o, x, 0, door, x, 1, door, Blocks.AIR);
        fill(level, o, x - 4, 5, z - 4, x + 4, 5, z + 4, t.roof());
        fill(level, o, x - 2, 6, z - 2, x + 2, 6, z + 2, t.roof());
        fill(level, o, x, 7, z, x, 7, z, t.trim());
        fill(level, o, x, 4, z, x, 4, z, t.light());
        fill(level, o, x - 2, 0, z + 2, x - 2, 0, z + 2, Blocks.CRAFTING_TABLE);
        fill(level, o, x + 2, 0, z + 2, x + 2, 0, z + 2, Blocks.CHEST);
    }
}
