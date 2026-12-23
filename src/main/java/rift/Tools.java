package rift;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.blocks.BlockStateArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.state.BlockState;

/** Commands, homes, a small block editor, vein mining, gems and damage rules. */
final class Tools {
    private static final int MAX_EDIT = 32768;
    private static final Map<UUID, BlockPos> POS1 = new HashMap<>();
    private static final Map<UUID, BlockPos> POS2 = new HashMap<>();
    private record Undo(ServerLevel level, Map<BlockPos, BlockState> blocks) {}
    private static final Map<UUID, Undo> UNDO = new HashMap<>();
    private static int ticks;

    static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) -> {
            dispatcher.register(Commands.literal("rift")
                .executes(c -> {
                    Panel.open(c.getSource().getPlayerOrException());
                    return 1;
                })
                .then(Commands.literal("pos1").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).executes(c -> mark(c, POS1)))
                .then(Commands.literal("pos2").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).executes(c -> mark(c, POS2)))
                .then(Commands.literal("set").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                    .then(Commands.argument("block", BlockStateArgument.block(access))
                        .executes(c -> fill(c, BlockStateArgument.getBlock(c, "block").getState()))))
                .then(Commands.literal("undo").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).executes(Tools::undo)));

            dispatcher.register(Commands.literal("sethome").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                if (!Rift.on("homes")) return say(p, "Homes are turned off.");
                Rift.set("home." + p.getUUID(), p.level().dimension() + ";" + p.getX() + ";" + p.getY() + ";" + p.getZ());
                return say(p, "Home saved.");
            }));

            dispatcher.register(Commands.literal("home").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                String home = Rift.on("homes") ? Rift.get("home." + p.getUUID()) : null;
                if (home == null) return say(p, "No home available.");
                if (p.getLastHurtByMob() != null) return say(p, "You can't go home during a fight.");
                String[] part = home.split(";");
                for (ServerLevel level : p.level().getServer().getAllLevels()) {
                    if (!level.dimension().toString().equals(part[0])) continue;
                    p.teleportTo(level, Double.parseDouble(part[1]), Double.parseDouble(part[2]),
                        Double.parseDouble(part[3]), Set.of(), p.getYRot(), p.getXRot(), true);
                    return say(p, "Welcome home.");
                }
                return say(p, "That world is missing.");
            }));
        });

        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayer p)) return true;
            return !(Rift.on("nofall") && source.is(DamageTypeTags.IS_FALL));
        });

        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (!(world instanceof ServerLevel level) || !player.isShiftKeyDown()) return;
            boolean tree = Rift.on("treefeller") && state.is(BlockTags.LOGS);
            boolean ore = Rift.on("veinminer") && (state.is(BlockTags.COAL_ORES) || state.is(BlockTags.IRON_ORES)
                || state.is(BlockTags.COPPER_ORES) || state.is(BlockTags.GOLD_ORES) || state.is(BlockTags.DIAMOND_ORES)
                || state.is(BlockTags.REDSTONE_ORES) || state.is(BlockTags.LAPIS_ORES) || state.is(BlockTags.EMERALD_ORES))
                && player.hasCorrectToolForDrops(state);
            if (!tree && !ore) return;
            ArrayDeque<BlockPos> queue = new ArrayDeque<>();
            Set<BlockPos> seen = new HashSet<>();
            queue.add(pos);
            int broken = 0;
            while (!queue.isEmpty() && broken < 64) {
                BlockPos at = queue.poll();
                for (BlockPos near : BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(1, 1, 1))) {
                    BlockPos next = near.immutable();
                    if (broken < 64 && seen.add(next) && level.getBlockState(next).is(state.getBlock())) {
                        level.destroyBlock(next, true, player);
                        queue.add(next);
                        broken++;
                    }
                }
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (++ticks % 20 != 0) return;
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (Rift.on("level")) {
                    Rift.setHearts(p, 5 + p.experienceLevel);
                    if (p.getHealth() > p.getMaxHealth()) p.setHealth(p.getMaxHealth());
                }
                if (!Rift.on("gems")) continue;
                for (InteractionHand hand : InteractionHand.values()) {
                    CustomData data = p.getItemInHand(hand).get(DataComponents.CUSTOM_DATA);
                    String type = data == null ? "" : data.copyTag().getStringOr("rift", "");
                    var effect = switch (type) {
                        case "gem_speed" -> MobEffects.SPEED;
                        case "gem_fire" -> MobEffects.FIRE_RESISTANCE;
                        case "gem_guard" -> MobEffects.RESISTANCE;
                        default -> null;
                    };
                    if (effect != null) p.addEffect(new MobEffectInstance(effect, 60, 0));
                }
            }
        });
    }

    private static int say(ServerPlayer p, String text) {
        p.sendSystemMessage(Component.literal(text));
        return 1;
    }

    private static int mark(CommandContext<CommandSourceStack> c, Map<UUID, BlockPos> map) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        map.put(p.getUUID(), p.blockPosition());
        return say(p, "Corner set at " + p.blockPosition().toShortString());
    }

    private static int fill(CommandContext<CommandSourceStack> c, BlockState block) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        BlockPos a = POS1.get(p.getUUID()), b = POS2.get(p.getUUID());
        if (a == null || b == null) return say(p, "Set pos1 and pos2 first.");
        long size = (long) (Math.abs(a.getX() - b.getX()) + 1) * (Math.abs(a.getY() - b.getY()) + 1)
            * (Math.abs(a.getZ() - b.getZ()) + 1);
        if (size > MAX_EDIT) return say(p, "Too big. The limit is " + MAX_EDIT + " blocks.");
        ServerLevel level = p.level();
        Map<BlockPos, BlockState> old = new HashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(a, b)) {
            old.put(pos.immutable(), level.getBlockState(pos));
            level.setBlock(pos, block, 3);
        }
        UNDO.put(p.getUUID(), new Undo(level, old));
        return say(p, "Changed " + size + " blocks.");
    }

    private static int undo(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        Undo last = UNDO.remove(p.getUUID());
        if (last == null) return say(p, "Nothing to undo.");
        last.blocks().forEach((pos, state) -> last.level().setBlock(pos, state, 3));
        return say(p, "Undone.");
    }
}
