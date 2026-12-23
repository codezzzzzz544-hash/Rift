package rift;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Team wars with a short tutorial. Wars and requests end when the server stops. */
final class Wars {
    private static final String PREFIX = "rift_team_";
    private static final Set<Set<String>> WARS = new HashSet<>();
    // team that was challenged -> team that challenged it
    private static final Map<String, String> REQUESTS = new HashMap<>();

    static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) ->
            dispatcher.register(Commands.literal("war")
                .executes(c -> tutorial(c.getSource().getPlayerOrException()))
                .then(Commands.literal("join").then(Commands.argument("team", StringArgumentType.word())
                    .executes(c -> join(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "team")))))
                .then(Commands.literal("declare").then(Commands.argument("team", StringArgumentType.word())
                    .executes(c -> declare(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "team")))))
                .then(Commands.literal("accept").executes(c -> accept(c.getSource().getPlayerOrException())))
                .then(Commands.literal("surrender").executes(c -> surrender(c.getSource().getPlayerOrException())))));

        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayer victim) || !(source.getEntity() instanceof ServerPlayer attacker)
                || attacker == victim) return true;
            String a = team(attacker), b = team(victim);
            if (a != null && a.equals(b)) return false;
            return !Rift.on("nopvp") || atWar(a, b);
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer p = handler.getPlayer();
            if (p.addTag("rift_welcomed")) say(p, "Lead a side with /side nether or /side null. Type /war for wars.");
        });
    }

    static boolean atWar(String a, String b) {
        return a != null && b != null && !a.equals(b) && WARS.contains(Set.of(a, b));
    }

    static String team(ServerPlayer p) {
        for (String tag : p.getTags()) if (tag.startsWith(PREFIX)) return tag.substring(PREFIX.length());
        return null;
    }

    private static int say(ServerPlayer p, String text) {
        p.sendSystemMessage(Component.literal(text));
        return 1;
    }

    private static void announce(MinecraftServer server, String text) {
        server.getPlayerList().getPlayers().forEach(p -> say(p, text));
    }

    private static int tutorial(ServerPlayer p) {
        say(p, "=== How to start a war ===");
        say(p, "1. Pick a team: /war join red");
        say(p, "2. Friends join the same team. Enemies join another, like blue.");
        say(p, "3. Challenge them: /war declare blue");
        say(p, "4. Someone on blue types: /war accept");
        say(p, "5. Fight! To give up, type: /war surrender");
        String mine = team(p);
        return say(p, mine == null ? "You have no team yet." : "Your team: " + mine);
    }

    static int join(ServerPlayer p, String name) {
        String old = team(p);
        if (old != null) {
            if (WARS.stream().anyMatch(w -> w.contains(old))) return say(p, "You can't switch teams during a war.");
            p.removeTag(PREFIX + old);
        }
        p.addTag(PREFIX + name.toLowerCase());
        return say(p, "You joined team " + name.toLowerCase() + ".");
    }

    static int declare(ServerPlayer p, String name) {
        String mine = team(p), target = name.toLowerCase();
        if (mine == null) return say(p, "Join a team first: /war join <name>");
        if (mine.equals(target)) return say(p, "You can't fight your own team.");
        MinecraftServer server = p.level().getServer();
        if (server.getPlayerList().getPlayers().stream().noneMatch(o -> target.equals(team(o))))
            return say(p, "Nobody online is on team " + target + ".");
        if (atWar(mine, target)) return say(p, "You're already at war.");
        REQUESTS.put(target, mine);
        announce(server, mine + " challenged " + target + " to war! " + target + " can type /war accept");
        return 1;
    }

    static int accept(ServerPlayer p) {
        String mine = team(p);
        String from = mine == null ? null : REQUESTS.remove(mine);
        if (from == null) return say(p, "Nobody has challenged your team.");
        WARS.add(Set.of(mine, from));
        announce(p.level().getServer(), "WAR: " + from + " vs " + mine + "!");
        return 1;
    }

    static int surrender(ServerPlayer p) {
        String mine = team(p);
        if (mine == null || !WARS.removeIf(w -> w.contains(mine))) return say(p, "Your team isn't at war.");
        announce(p.level().getServer(), "Team " + mine + " surrendered.");
        return 1;
    }
}
